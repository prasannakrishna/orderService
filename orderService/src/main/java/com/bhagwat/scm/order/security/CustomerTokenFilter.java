package com.bhagwat.scm.order.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.server.PathContainer;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * Checks Keycloak customer tokens (realm "commart") on customer-owned endpoints.
 *
 * Modes (property commart.auth.mode):
 *   OFF     - filter does nothing.
 *   SHADOW  - validates and logs what WOULD be rejected, never blocks. Use while the app still sends legacy tokens.
 *   ENFORCE - rejects with 401 (missing/invalid token) or 403 (not a customer token, or token belongs to another customer).
 *
 * A rule with a {customerId} path variable also requires the token's customer id to equal that path value.
 * A rule without it (checkId=false) only requires a valid customer token (customer id is in the request body).
 */
public class CustomerTokenFilter extends OncePerRequestFilter {

    public enum Mode { OFF, SHADOW, ENFORCE }

    public record Rule(String method, String pattern, boolean checkId) { }

    private record CompiledRule(String method, PathPattern pattern, boolean checkId) { }

    private record Decision(boolean allowed, int status, String reason) {
        static Decision ok() { return new Decision(true, 200, "ok"); }
        static Decision deny(int status, String reason) { return new Decision(false, status, reason); }
    }

    public static final String CUSTOMER_ID_ATTRIBUTE = "commart.customerId";

    private static final Logger log = LoggerFactory.getLogger(CustomerTokenFilter.class);

    private final Mode mode;
    private final JwtDecoder decoder;
    private final String customerIdClaim;
    private final List<CompiledRule> rules;

    public CustomerTokenFilter(Mode mode, JwtDecoder decoder, String customerIdClaim, List<Rule> rules) {
        this.mode = mode;
        this.decoder = decoder;
        this.customerIdClaim = customerIdClaim;
        PathPatternParser parser = new PathPatternParser();
        this.rules = rules.stream()
                .map(r -> new CompiledRule(r.method(), parser.parse(r.pattern()), r.checkId()))
                .toList();
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return mode == Mode.OFF || "OPTIONS".equalsIgnoreCase(request.getMethod());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String uri = request.getRequestURI().substring(request.getContextPath().length());
        PathContainer path = PathContainer.parsePath(uri);

        CompiledRule matched = null;
        Map<String, String> vars = Map.of();
        for (CompiledRule rule : rules) {
            if (!rule.method().equalsIgnoreCase(request.getMethod())) continue;
            PathPattern.PathMatchInfo info = rule.pattern().matchAndExtract(path);
            if (info != null) {
                matched = rule;
                vars = info.getUriVariables();
                break;
            }
        }
        if (matched == null) {
            chain.doFilter(request, response);
            return;
        }

        Decision decision = evaluate(request, matched.checkId() ? vars.get("customerId") : null);
        if (decision.allowed()) {
            chain.doFilter(request, response);
            return;
        }
        if (mode == Mode.SHADOW) {
            log.warn("[auth-shadow] would reject {} {} -> {} ({})",
                    request.getMethod(), request.getRequestURI(), decision.status(), decision.reason());
            chain.doFilter(request, response);
            return;
        }
        log.warn("[auth] rejected {} {} -> {} ({})",
                request.getMethod(), request.getRequestURI(), decision.status(), decision.reason());
        response.setStatus(decision.status());
        response.setContentType("application/json");
        response.getWriter().write("{\"error\":\"" + (decision.status() == 401 ? "unauthorized" : "forbidden") + "\"}");
    }

    private Decision evaluate(HttpServletRequest request, String expectedCustomerId) {
        String header = request.getHeader("Authorization");
        if (header == null || !header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return Decision.deny(401, "missing bearer token");
        }
        Jwt jwt;
        try {
            jwt = decoder.decode(header.substring(7).trim());
        } catch (JwtException e) {
            return Decision.deny(401, "invalid token: " + e.getMessage());
        }
        if (!"CUSTOMER".equals(jwt.getClaimAsString("userType"))) {
            return Decision.deny(403, "not a customer token");
        }
        String tokenCustomerId = jwt.getClaimAsString(customerIdClaim);
        if (tokenCustomerId == null || tokenCustomerId.isBlank()) {
            tokenCustomerId = jwt.getSubject();
        }
        if (tokenCustomerId == null || tokenCustomerId.isBlank()) {
            return Decision.deny(401, "token has no customer id");
        }
        if (expectedCustomerId != null && !expectedCustomerId.equalsIgnoreCase(tokenCustomerId)) {
            return Decision.deny(403, "token belongs to a different customer");
        }
        request.setAttribute(CUSTOMER_ID_ATTRIBUTE, tokenCustomerId);
        return Decision.ok();
    }
}
