package com.basarsy.skyline.common.security;

import java.security.interfaces.RSAPublicKey;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The public key every service verifies access tokens with. Only skyline-auth holds the private key, so a
 * compromised service can read tokens but not mint them. No default: startup fails if the key is missing, is not
 * an RSA public key, or is shorter than 2048 bits.
 *
 * @param publicKey X.509 SubjectPublicKeyInfo PEM ({@code BEGIN PUBLIC KEY})
 */
@ConfigurationProperties(prefix = "jwt")
public record JwtProperties(String publicKey) {

    public JwtProperties {
        if (publicKey == null || publicKey.isBlank()) {
            throw new IllegalStateException(
                    "jwt.public-key is not set. Provide it via the JWT_PUBLIC_KEY environment variable.");
        }
        verificationKey(publicKey);
    }

    public RSAPublicKey verificationKey() {
        return verificationKey(publicKey);
    }

    private static RSAPublicKey verificationKey(String pem) {
        try {
            return PemKeys.rsaPublicKey(pem);
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("jwt.public-key (JWT_PUBLIC_KEY) is invalid: " + ex.getMessage(), ex);
        }
    }
}
