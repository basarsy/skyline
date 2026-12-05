package com.basarsy.skyline.common.security;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/**
 * Reads the RSA keys the services are configured with, as PEM text from environment variables. Line breaks are
 * optional (a one-line PEM, or one with literal {@code \n}s, reads the same), so the value survives however it
 * was put into the environment.
 */
public final class PemKeys {

    /** The size below which RSA signatures are no longer considered safe (and which jjwt enforces for RS256). */
    public static final int MIN_RSA_KEY_BITS = 2048;

    private static final String PUBLIC_KEY_LABEL = "PUBLIC KEY";
    private static final String PRIVATE_KEY_LABEL = "PRIVATE KEY";

    private PemKeys() {}

    /** An X.509 SubjectPublicKeyInfo PEM ({@code BEGIN PUBLIC KEY}), as {@code openssl pkey -pubout} writes it. */
    public static RSAPublicKey rsaPublicKey(String pem) {
        try {
            var key = (RSAPublicKey) KeyFactory.getInstance("RSA")
                    .generatePublic(new X509EncodedKeySpec(der(pem, PUBLIC_KEY_LABEL)));
            requireStrong(key.getModulus().bitLength());
            return key;
        } catch (GeneralSecurityException | ClassCastException ex) {
            throw new IllegalArgumentException("not an RSA public key", ex);
        }
    }

    /** A PKCS#8 PEM ({@code BEGIN PRIVATE KEY}), as {@code openssl genpkey} writes it. */
    public static RSAPrivateKey rsaPrivateKey(String pem) {
        try {
            var key = (RSAPrivateKey) KeyFactory.getInstance("RSA")
                    .generatePrivate(new PKCS8EncodedKeySpec(der(pem, PRIVATE_KEY_LABEL)));
            requireStrong(key.getModulus().bitLength());
            return key;
        } catch (GeneralSecurityException | ClassCastException ex) {
            throw new IllegalArgumentException("not an RSA private key", ex);
        }
    }

    private static byte[] der(String pem, String label) {
        var begin = "-----BEGIN " + label + "-----";
        var end = "-----END " + label + "-----";
        int from = pem.indexOf(begin);
        int to = pem.indexOf(end);
        if (from < 0 || to < from) {
            throw new IllegalArgumentException("expected a PEM between '" + begin + "' and '" + end + "'");
        }
        var body = pem.substring(from + begin.length(), to).replace("\\n", "").replaceAll("\\s+", "");
        try {
            return Base64.getDecoder().decode(body);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("the PEM body is not base64", ex);
        }
    }

    private static void requireStrong(int bits) {
        if (bits < MIN_RSA_KEY_BITS) {
            throw new IllegalArgumentException(
                    "the RSA key has " + bits + " bits; at least " + MIN_RSA_KEY_BITS + " are required");
        }
    }
}
