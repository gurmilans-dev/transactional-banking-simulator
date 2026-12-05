package io.github.gurmilansdev.bankingsim.platform.security.internal;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.core.io.Resource;

/**
 * Security settings, {@code bankingsim.security.*}. The signing keys always come from configuration,
 * never generated at startup, so restarts and several instances share them (ADR-0008).
 *
 * @param allowedOrigins origins allowed on refresh and logout
 */
@ConfigurationProperties("bankingsim.security")
record SecurityProperties(Jwt jwt, @DefaultValue("http://localhost:5173") List<String> allowedOrigins) {

    /**
     * @param privateKey PKCS#8 PEM of the RSA signing key
     * @param publicKey X.509 PEM of the matching public key
     * @param keyId the {@code kid} of the tokens
     * @param clockSkew tolerance on {@code iat} and {@code exp}
     */
    record Jwt(Resource privateKey, Resource publicKey, @DefaultValue("bankingsim-1") String keyId,
            @DefaultValue("bankingsim") String issuer, @DefaultValue("bankingsim-api") String audience,
            @DefaultValue("10m") Duration accessTokenTtl, @DefaultValue("30s") Duration clockSkew) {
    }
}
