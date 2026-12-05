package com.basarsy.skyline.user.config;

import com.basarsy.skyline.common.security.PemKeys;
import java.security.interfaces.RSAPrivateKey;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * What only skyline-auth has: the private key access and refresh tokens are signed with, and their lifetimes.
 * Anyone holding the key can mint ADMIN tokens, so it has no default and is given to no other service; startup
 * fails if it is missing or is not an RSA private key of at least 2048 bits. That it matches the public key the
 * services verify with is checked by {@link com.basarsy.skyline.user.security.JwtSigner}.
 *
 * @param privateKey PKCS#8 PEM ({@code BEGIN PRIVATE KEY}), as {@code openssl genpkey} writes it
 */
@ConfigurationProperties(prefix = "jwt")
public record JwtSigningProperties(String privateKey, long accessTokenExpiryMs, long refreshTokenExpiryMs) {

    public JwtSigningProperties {
        if (privateKey == null || privateKey.isBlank()) {
            throw new IllegalStateException(
                    "jwt.private-key is not set. Provide it via the JWT_PRIVATE_KEY environment variable.");
        }
        signingKey(privateKey);
    }

    public RSAPrivateKey signingKey() {
        return signingKey(privateKey);
    }

    private static RSAPrivateKey signingKey(String pem) {
        try {
            return PemKeys.rsaPrivateKey(pem);
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("jwt.private-key (JWT_PRIVATE_KEY) is invalid: " + ex.getMessage(), ex);
        }
    }
}
