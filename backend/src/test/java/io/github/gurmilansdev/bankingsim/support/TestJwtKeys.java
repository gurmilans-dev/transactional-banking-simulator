package io.github.gurmilansdev.bankingsim.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;

/**
 * The signing keys of one test application context: generated in memory (no key in the
 * repository) and written to temporary PEM files, which the application reads exactly as it reads
 * real keys in production. Tests use the private key to forge tokens with a wrong profile.
 */
public final class TestJwtKeys {

    private final KeyPair keyPair;

    private final Path privateKeyFile;

    private final Path publicKeyFile;

    TestJwtKeys() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            this.keyPair = generator.generateKeyPair();
            Path directory = Files.createTempDirectory("bankingsim-test-keys");
            this.privateKeyFile = write(directory.resolve("jwt-private.pem"), "PRIVATE KEY", keyPair.getPrivate().getEncoded());
            this.publicKeyFile = write(directory.resolve("jwt-public.pem"), "PUBLIC KEY", keyPair.getPublic().getEncoded());
        }
        catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
        catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    public RSAPrivateKey privateKey() {
        return (RSAPrivateKey) keyPair.getPrivate();
    }

    public RSAPublicKey publicKey() {
        return (RSAPublicKey) keyPair.getPublic();
    }

    String privateKeyLocation() {
        return privateKeyFile.toUri().toString();
    }

    String publicKeyLocation() {
        return publicKeyFile.toUri().toString();
    }

    private static Path write(Path file, String type, byte[] der) throws IOException {
        String body = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(der);
        Files.writeString(file, "-----BEGIN " + type + "-----\n" + body + "\n-----END " + type + "-----\n");
        file.toFile().deleteOnExit();
        return file;
    }
}
