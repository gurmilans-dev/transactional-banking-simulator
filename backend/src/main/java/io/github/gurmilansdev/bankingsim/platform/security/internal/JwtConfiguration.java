package io.github.gurmilansdev.bankingsim.platform.security.internal;

import java.io.IOException;
import java.io.InputStream;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import io.github.gurmilansdev.bankingsim.platform.security.AccessTokens;
import io.github.gurmilansdev.bankingsim.platform.security.OriginPolicy;
import io.github.gurmilansdev.bankingsim.platform.security.Role;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.proc.DefaultJOSEObjectTypeVerifier;
import com.nimbusds.jwt.proc.BadJWTException;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.security.converter.RsaKeyConverters;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;

/**
 * The access token profile of ADR-0008, in one place: the same settings sign and verify.
 *
 * <p>Verification accepts only RS256 (so {@code none} and HS256 are refused), only {@code typ:
 * at+jwt}, the configured issuer and audience, a valid time with 30 seconds of tolerance, every
 * mandatory claim, and only known roles.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(SecurityProperties.class)
class JwtConfiguration {

    static final String ROLES = "roles";

    static final String SECURITY_VERSION = "av";

    static final JOSEObjectType ACCESS_TOKEN_TYPE = new JOSEObjectType("at+jwt");

    private static final List<String> REQUIRED_CLAIMS = List.of(JwtClaimNames.ISS, JwtClaimNames.AUD,
            JwtClaimNames.SUB, JwtClaimNames.IAT, JwtClaimNames.EXP, JwtClaimNames.JTI, ROLES, SECURITY_VERSION);

    private static final Set<String> KNOWN_ROLES =
            Arrays.stream(Role.values()).map(Enum::name).collect(Collectors.toUnmodifiableSet());

    @Bean
    JwtEncoder jwtEncoder(SecurityProperties properties) {
        SecurityProperties.Jwt jwt = properties.jwt();
        RSAKey key = new RSAKey.Builder(publicKey(jwt.publicKey()))
                .privateKey(privateKey(jwt.privateKey()))
                .keyID(jwt.keyId())
                .build();
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(key)));
    }

    @Bean
    JwtDecoder jwtDecoder(SecurityProperties properties, Clock clock) {
        SecurityProperties.Jwt jwt = properties.jwt();
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(publicKey(jwt.publicKey()))
                .signatureAlgorithm(SignatureAlgorithm.RS256)
                .jwtProcessorCustomizer(processor -> {
                    processor.setJWSTypeVerifier(new DefaultJOSEObjectTypeVerifier<>(ACCESS_TOKEN_TYPE));
                    // Presence is checked here, on the claims as signed: Spring Security's conversion, which
                    // runs before its validators, fills a missing iat in with exp minus one second.
                    processor.setJWTClaimsSetVerifier((claims, context) -> {
                        for (String claim : REQUIRED_CLAIMS) {
                            if (claims.getClaim(claim) == null) {
                                throw new BadJWTException("Missing claim " + claim);
                            }
                        }
                    });
                })
                .build();

        JwtTimestampValidator time = new JwtTimestampValidator(jwt.clockSkew());
        time.setClock(clock);
        List<OAuth2TokenValidator<Jwt>> validators = List.of(
                time,
                new JwtIssuerValidator(jwt.issuer()),
                new JwtClaimValidator<Collection<String>>(JwtClaimNames.AUD,
                        audience -> audience != null && audience.contains(jwt.audience())),
                new JwtClaimValidator<Collection<String>>(ROLES,
                        roles -> roles != null && !roles.isEmpty() && KNOWN_ROLES.containsAll(roles)));
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(validators));
        return decoder;
    }

    /** The {@code roles} claim becomes the authorities {@code ROLE_CUSTOMER}, {@code ROLE_OPERATOR}… */
    @Bean
    JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtGrantedAuthoritiesConverter authorities = new JwtGrantedAuthoritiesConverter();
        authorities.setAuthoritiesClaimName(ROLES);
        authorities.setAuthorityPrefix("ROLE_");
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(authorities);
        return converter;
    }

    @Bean
    AccessTokens accessTokens(JwtEncoder encoder, SecurityProperties properties, Clock clock) {
        SecurityProperties.Jwt jwt = properties.jwt();
        return (userId, roles, securityVersion) -> {
            Instant issuedAt = clock.instant();
            JwtClaimsSet claims = JwtClaimsSet.builder()
                    .issuer(jwt.issuer())
                    .audience(List.of(jwt.audience()))
                    .subject(userId.toString())
                    .issuedAt(issuedAt)
                    .expiresAt(issuedAt.plus(jwt.accessTokenTtl()))
                    .id(UUID.randomUUID().toString())
                    .claim(ROLES, roles.stream().map(Enum::name).sorted().toList())
                    .claim(SECURITY_VERSION, securityVersion)
                    .build();
            JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256)
                    .type(ACCESS_TOKEN_TYPE.getType())
                    .keyId(jwt.keyId())
                    .build();
            String value = encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
            return new AccessTokens.Issued(value, jwt.accessTokenTtl());
        };
    }

    @Bean
    OriginPolicy originPolicy(SecurityProperties properties) {
        Set<String> allowed = Set.copyOf(properties.allowedOrigins());
        return origin -> origin != null && !"null".equals(origin) && allowed.contains(origin);
    }

    private static RSAPublicKey publicKey(Resource resource) {
        try (InputStream in = Objects.requireNonNull(resource, "bankingsim.security.jwt.public-key").getInputStream()) {
            return RsaKeyConverters.x509().convert(in);
        }
        catch (IOException ex) {
            throw new IllegalStateException("Cannot read the JWT public key " + resource, ex);
        }
    }

    private static RSAPrivateKey privateKey(Resource resource) {
        try (InputStream in = Objects.requireNonNull(resource, "bankingsim.security.jwt.private-key").getInputStream()) {
            return RsaKeyConverters.pkcs8().convert(in);
        }
        catch (IOException ex) {
            throw new IllegalStateException("Cannot read the JWT private key " + resource, ex);
        }
    }
}
