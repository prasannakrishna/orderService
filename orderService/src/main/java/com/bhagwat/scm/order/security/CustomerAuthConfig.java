package com.bhagwat.scm.order.security;

import com.bhagwat.scm.order.security.CustomerTokenFilter.Mode;
import com.bhagwat.scm.order.security.CustomerTokenFilter.Rule;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import java.util.List;
import java.util.Locale;

/**
 * Customer token check for the order service.
 *
 * Properties (all optional):
 *   commart.auth.mode             off | shadow | enforce   (default shadow)
 *   commart.auth.issuer-uri       default http://localhost:8181/realms/commart
 *   commart.auth.jwk-set-uri      default {issuer-uri}/protocol/openid-connect/certs
 *   commart.auth.audience         default commart-api
 *   commart.auth.customer-id-claim default customerId (falls back to sub)
 */
@Configuration
public class CustomerAuthConfig {

    /** Customer-owned routes. Only the by-customer listing carries the customer id in the path; order-by-id routes are not covered yet. */
    static final List<Rule> RULES = List.of(
            new Rule("GET", "/api/v1/orders/customer/{customerId}", true));

    @Bean
    public FilterRegistrationBean<CustomerTokenFilter> customerTokenFilterRegistration(
            @Value("${commart.auth.mode:shadow}") String mode,
            @Value("${commart.auth.issuer-uri:http://localhost:8181/realms/commart}") String issuerUri,
            @Value("${commart.auth.jwk-set-uri:}") String jwkSetUri,
            @Value("${commart.auth.audience:commart-api}") String audience,
            @Value("${commart.auth.customer-id-claim:customerId}") String customerIdClaim) {

        Mode parsed = Mode.valueOf(mode.trim().toUpperCase(Locale.ROOT));
        String jwks = jwkSetUri.isBlank() ? issuerUri + "/protocol/openid-connect/certs" : jwkSetUri;
        // The decoder does not contact Keycloak until the first token is decoded.
        JwtDecoder decoder = withValidators(NimbusJwtDecoder.withJwkSetUri(jwks).build(), issuerUri, audience);

        FilterRegistrationBean<CustomerTokenFilter> bean =
                new FilterRegistrationBean<>(new CustomerTokenFilter(parsed, decoder, customerIdClaim, RULES));
        bean.addUrlPatterns("/api/*");
        bean.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
        return bean;
    }

    /** Adds issuer, expiry and audience validation to a decoder. Package-visible so tests can reuse it. */
    static JwtDecoder withValidators(NimbusJwtDecoder decoder, String issuerUri, String audience) {
        OAuth2TokenValidator<Jwt> audienceValidator = jwt ->
                jwt.getAudience() != null && jwt.getAudience().contains(audience)
                        ? OAuth2TokenValidatorResult.success()
                        : OAuth2TokenValidatorResult.failure(
                                new OAuth2Error("invalid_token", "token audience does not include " + audience, null));
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(issuerUri), audienceValidator));
        return decoder;
    }
}
