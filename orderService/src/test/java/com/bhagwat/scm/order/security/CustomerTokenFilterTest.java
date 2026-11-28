package com.bhagwat.scm.order.security;

import com.bhagwat.scm.order.security.CustomerTokenFilter.Mode;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CustomerTokenFilterTest {

    private static final String ISSUER = "http://localhost:8181/realms/commart";
    private static final String CUSTOMER = "c1111111-1111-1111-1111-111111111111";
    private static final String OTHER = "c2222222-2222-2222-2222-222222222222";
    private static final String PATH = "/api/v1/orders/customer/";

    private static RSAPrivateKey privateKey;
    private static JwtDecoder decoder;

    @BeforeAll
    static void keys() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        KeyPair pair = gen.generateKeyPair();
        privateKey = (RSAPrivateKey) pair.getPrivate();
        decoder = CustomerAuthConfig.withValidators(
                NimbusJwtDecoder.withPublicKey((RSAPublicKey) pair.getPublic()).build(), ISSUER, "commart-api");
    }

    private static String token(String issuer, String audience, String userType, String customerId, long ttlMs)
            throws Exception {
        JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder()
                .issuer(issuer).subject("kc-sub").audience(audience)
                .issueTime(new Date(System.currentTimeMillis() - 200_000))
                .expirationTime(new Date(System.currentTimeMillis() + ttlMs));
        if (userType != null) claims.claim("userType", userType);
        if (customerId != null) claims.claim("customerId", customerId);
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims.build());
        jwt.sign(new RSASSASigner(privateKey));
        return jwt.serialize();
    }

    private static String good(String id) throws Exception {
        return token(ISSUER, "commart-api", "CUSTOMER", id, 60_000);
    }

    private record Result(MockHttpServletResponse response, boolean chainReached) { }

    private static Result run(Mode mode, String method, String path, String bearer) throws Exception {
        CustomerTokenFilter filter = new CustomerTokenFilter(mode, decoder, "customerId", CustomerAuthConfig.RULES);
        MockHttpServletRequest req = new MockHttpServletRequest(method, path);
        if (bearer != null) req.addHeader("Authorization", "Bearer " + bearer);
        MockHttpServletResponse res = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(req, res, chain);
        return new Result(res, chain.getRequest() != null);
    }

    @Test
    void ownOrders_pass() throws Exception {
        assertEquals(true, run(Mode.ENFORCE, "GET", PATH + CUSTOMER, good(CUSTOMER)).chainReached());
    }

    @Test
    void noToken_is401() throws Exception {
        assertEquals(401, run(Mode.ENFORCE, "GET", PATH + CUSTOMER, null).response().getStatus());
    }

    @Test
    void otherCustomersOrders_is403() throws Exception {
        assertEquals(403, run(Mode.ENFORCE, "GET", PATH + OTHER, good(CUSTOMER)).response().getStatus());
    }

    @Test
    void expiredWrongAudienceAndOrgRealmTokens_are401() throws Exception {
        assertEquals(401, run(Mode.ENFORCE, "GET", PATH + CUSTOMER,
                token(ISSUER, "commart-api", "CUSTOMER", CUSTOMER, -60_000)).response().getStatus());
        assertEquals(401, run(Mode.ENFORCE, "GET", PATH + CUSTOMER,
                token(ISSUER, "account", "CUSTOMER", CUSTOMER, 60_000)).response().getStatus());
        assertEquals(401, run(Mode.ENFORCE, "GET", PATH + CUSTOMER,
                token("http://localhost:8181/realms/scm", "commart-api", null, CUSTOMER, 60_000)).response().getStatus());
    }

    @Test
    void otherOrderRoutesAndPreflight_areUntouched() throws Exception {
        assertEquals(true, run(Mode.ENFORCE, "GET", "/api/v1/orders/some-order-id", null).chainReached());
        assertEquals(true, run(Mode.ENFORCE, "POST", "/orders", null).chainReached());
        assertEquals(true, run(Mode.ENFORCE, "OPTIONS", PATH + CUSTOMER, null).chainReached());
    }

    @Test
    void shadowNeverBlocks() throws Exception {
        assertEquals(true, run(Mode.SHADOW, "GET", PATH + CUSTOMER, null).chainReached());
    }
}
