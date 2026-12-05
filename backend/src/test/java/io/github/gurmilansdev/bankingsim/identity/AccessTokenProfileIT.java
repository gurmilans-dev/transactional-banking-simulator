package io.github.gurmilansdev.bankingsim.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import io.github.gurmilansdev.bankingsim.identity.IdentityClient.Signed;
import io.github.gurmilansdev.bankingsim.support.IntegrationTest;
import io.github.gurmilansdev.bankingsim.support.TestClock;
import io.github.gurmilansdev.bankingsim.support.TestJwtKeys;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.PlainHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * The access token profile of ADR-0008: a token forged with the right key and the right profile is
 * accepted, and each single deviation from the profile is refused with 401.
 */
@IntegrationTest
class AccessTokenProfileIT {

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private TestJwtKeys keys;

    @Autowired
    private TestClock clock;

    private IdentityClient client;

    private Signed user;

    @BeforeEach
    void signUp() {
        client = new IdentityClient(mvc);
        user = client.signUp();
    }

    @AfterEach
    void resetTheClock() {
        clock.reset();
    }

    @Test
    void theIssuedTokenAndAForgedTokenWithTheRightProfileAreAccepted() throws Exception {
        assertThat(client.me(user.accessToken())).hasStatusOk();
        // The baseline: without it, every rejection below could pass for the wrong reason.
        assertThat(client.me(rs256(header -> { }, claims -> { }))).hasStatusOk();
    }

    @Test
    void aTamperedSignatureIsRefused() throws Exception {
        String token = rs256(header -> { }, claims -> { });
        String tampered = token.substring(0, token.length() - 4) + (token.endsWith("AAAA") ? "BBBB" : "AAAA");

        assertRefused(tampered);
    }

    @Test
    void anyAlgorithmOtherThanRs256IsRefused() throws Exception {
        SignedJWT hs256 = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256).type(new JOSEObjectType("at+jwt"))
                .build(), claims(builder -> { }));
        hs256.sign(new MACSigner(new byte[32]));
        PlainJWT none = new PlainJWT(new PlainHeader.Builder().type(new JOSEObjectType("at+jwt")).build(),
                claims(builder -> { }));

        assertRefused(hs256.serialize());
        assertRefused(none.serialize());
    }

    @Test
    void aTokenSignedWithAnotherKeyIsRefused() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);

        assertRefused(rs256((RSAPrivateKey) generator.generateKeyPair().getPrivate(), header -> { }, claims -> { }));
    }

    @Test
    void theWrongTypeIssuerOrAudienceIsRefused() throws Exception {
        assertRefused(rs256(header -> header.type(JOSEObjectType.JWT), claims -> { }));
        assertRefused(rs256(header -> { }, claims -> claims.issuer("someone-else")));
        assertRefused(rs256(header -> { }, claims -> claims.audience("another-api")));
    }

    @Test
    void aMissingClaimOrAnUnknownRoleIsRefused() throws Exception {
        assertRefused(rs256(header -> { }, claims -> claims.jwtID(null)));
        assertRefused(rs256(header -> { }, claims -> claims.claim("av", null)));
        assertRefused(rs256(header -> { }, claims -> claims.claim("roles", null)));
        assertRefused(rs256(header -> { }, claims -> claims.claim("roles", List.of("CUSTOMER", "SUPERUSER"))));
        assertRefused(rs256(header -> { }, claims -> claims.issueTime(null)));
    }

    @Test
    void anExpiredTokenIsRefusedOnceTheToleranceIsOver() {
        // Ten minutes of life plus thirty seconds of tolerance, measured on the application clock.
        clock.advance(Duration.ofMinutes(10).plusSeconds(20));
        assertThat(client.me(user.accessToken())).hasStatusOk();

        clock.advance(Duration.ofSeconds(20));
        assertRefused(user.accessToken());
    }

    private void assertRefused(String token) {
        assertThat(client.me(token)).hasStatus(401).hasHeader("WWW-Authenticate", "Bearer");
    }

    private String rs256(Consumer<JWSHeader.Builder> header, Consumer<JWTClaimsSet.Builder> claims) throws Exception {
        return rs256(keys.privateKey(), header, claims);
    }

    private String rs256(RSAPrivateKey key, Consumer<JWSHeader.Builder> headerChanges,
            Consumer<JWTClaimsSet.Builder> claimChanges) throws Exception {
        JWSHeader.Builder header = new JWSHeader.Builder(JWSAlgorithm.RS256).type(new JOSEObjectType("at+jwt"))
                .keyID("bankingsim-1");
        headerChanges.accept(header);
        SignedJWT jwt = new SignedJWT(header.build(), claims(claimChanges));
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    private JWTClaimsSet claims(Consumer<JWTClaimsSet.Builder> changes) {
        Instant now = clock.instant();
        JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder()
                .issuer("bankingsim")
                .audience("bankingsim-api")
                .subject(user.userId())
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plus(Duration.ofMinutes(10))))
                .jwtID(UUID.randomUUID().toString())
                .claim("roles", List.of("CUSTOMER"))
                .claim("av", 0L);
        changes.accept(claims);
        return claims.build();
    }
}
