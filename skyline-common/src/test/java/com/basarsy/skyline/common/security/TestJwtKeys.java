package com.basarsy.skyline.common.security;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;

/**
 * TEST ONLY: an RSA key pair for signing and verifying JWTs in tests. It is published in this repository, so it
 * must never be configured anywhere real; production keys are generated per deployment (see README). Shared with
 * the other modules through skyline-common's test-jar. The public key is repeated in
 * {@code test-only-jwt-public-key.yml}, which the services' test profiles import.
 *
 * <p>The PEMs are on one line so that they fit in a {@code @TestPropertySource} property; {@link PemKeys} reads
 * both one-line and multi-line PEMs.
 */
public final class TestJwtKeys {

    public static final String PUBLIC_KEY_PEM = "-----BEGIN PUBLIC KEY-----"
            + "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEA2pB+aSgT6PEqpXL69uGIAo3DTn3XA2kj"
            + "YcF3sztnrazDA/W+JjxnPCJ3J5y9LEUU9B5uQOJhFVvJe8bNj3Ig6U9wPZpwkPVRz07HRhojm2Ej"
            + "8FOa1mHCXuqyAjdUngVew35CChx219b5yuf9fwOgx0VmXTC99dOWUgdhtbb/+3bvq6ntcyT2itau"
            + "6OVqkdAkLCN7/PXhAjG1U60x3ruJH1z38J8Hc5hc3+tn2QIkxXVTz8iFNNpuaSyPA99P8VZ2K8AZ"
            + "vka0GODfzn7fkVCyswD5zcpi5uz71tTLHUXF6LmituRPDARG9YaGBHM2KkLVTN6TKaZS9/hRohl5"
            + "9aXkgQIDAQAB"            + "-----END PUBLIC KEY-----";

    public static final String PRIVATE_KEY_PEM = "-----BEGIN PRIVATE KEY-----"
            + "MIIEvQIBADANBgkqhkiG9w0BAQEFAASCBKcwggSjAgEAAoIBAQDakH5pKBPo8Sqlcvr24YgCjcNO"
            + "fdcDaSNhwXezO2etrMMD9b4mPGc8IncnnL0sRRT0Hm5A4mEVW8l7xs2PciDpT3A9mnCQ9VHPTsdG"
            + "GiObYSPwU5rWYcJe6rICN1SeBV7DfkIKHHbX1vnK5/1/A6DHRWZdML3105ZSB2G1tv/7du+rqe1z"
            + "JPaK1q7o5WqR0CQsI3v89eECMbVTrTHeu4kfXPfwnwdzmFzf62fZAiTFdVPPyIU02m5pLI8D30/x"
            + "VnYrwBm+RrQY4N/Oft+RULKzAPnNymLm7PvW1MsdRcXouaK25E8MBEb1hoYEczYqQtVM3pMpplL3"
            + "+FGiGXn1peSBAgMBAAECggEAGew7YgOD4QQBl9/8Th3PwOXJfVzFjL0CmkyVAugP0vSDqMuTwvs1"
            + "D1fTJBqeAUssQgv97aor85mQWyLoLJRPvPxUBqpzoW3HRzxDvFfLU1mBJrbzzWuI3zMc69BeM+PV"
            + "KoCmGobnvY/czqkXUuI+RoQ/sNvgG/D9ijsf5qqOz+dCKPj4pEHpHtFBS8g+8P0IZATXQJ9xtLmJ"
            + "2cJVuNfTgEdA42y0Z3UCtKmA+zLmQt6XYg4yNTx2Bmy3Kw3r0fF2ATrbAGUPRc2huekaH3DqkJuK"
            + "rIqJBAuNhyJ3Jsc5g3fkDYImyCs5RVC9UBnioz08afM33vU/862zSMUjZGU9cQKBgQD8eVM+8cAt"
            + "eC1xkK6aeaOXdLuNfWy7tjDwrev8NQoF6bYy0L5Uz6ZLUiRhrCg1/gMbeIzssodzMATQsp/w8UNs"
            + "qxgU6hv1CbmISwuh0/eQJvB46gjuPgW4bRD0roGEVyxFG7iDmKDxATbjgwA0u+HHikC/5KUCXWyT"
            + "h6UClc+rbQKBgQDdne5sdtYiM+ExDwx32uqrDCOM9rxZGOncFkkuLk16pKYbGB5bW84qIj1FUgnN"
            + "6wUy0cNX2CmS9NMdeQeNHPLcn3zVhs1BlUySxxpy2FprUK4V+0OYNb7d4uX7Nmc9TBR6k0sB0KiM"
            + "tOlrFQW0XDyCA0/gCta7xmSmiieoXQQ85QKBgDUjzDO5anunidkXXMjCxX4BYeB7/8Darh5aXQsu"
            + "lrd74496hDURp6y+002DkMscdcb4bqD7Sqsh9kF+908dWNWshVsRk2TV8SkQspgTJ04+A+tPRyXu"
            + "BAI3YpQ9jqEuP/EjzohUPbu8R7NHRWnUCceX/9zj4R9ITqwWptKOebFZAoGABHsF8AFzENv1qJVC"
            + "TkYJyo2DRn1Sj4aWa9GzhxB+loUvqoqRSo2PnIB2tqkS86vVvhJJncQMCyGSBx2ETpEQQ++hiXuh"
            + "OLs5AhquaTYAlfzamC0tT61+f2Pv/GU8LxwTqerCcHX0gmvB8F1LcTsQKhzBB6mQb9lx/X/7j0ba"
            + "KBUCgYEAzKdbPhE4a2h2Zuc3Dq7VNjudGOyWYoHOMN3Jh+CQaZd7QZDzWygbXFzEOyeu6YDBGruB"
            + "4VuHMvR/G8JcgkXYTxhpym3REHp3yc6WOjTYMSIPkb1dmTTzyBHihwRk4/WYmLFgGA3ffGAwBNal"
            + "5DxAT07ITKF9LpWEXnjGUh2+Jgg="            + "-----END PRIVATE KEY-----";

    private TestJwtKeys() {}

    public static RSAPublicKey publicKey() {
        return PemKeys.rsaPublicKey(PUBLIC_KEY_PEM);
    }

    public static RSAPrivateKey privateKey() {
        return PemKeys.rsaPrivateKey(PRIVATE_KEY_PEM);
    }

    /** A fresh pair, for a token or a configuration signed by some key other than the test key. */
    public static KeyPair otherKeyPair() {
        try {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    public static String pem(PublicKey key) {
        return pem("PUBLIC KEY", key.getEncoded());
    }

    public static String pem(PrivateKey key) {
        return pem("PRIVATE KEY", key.getEncoded());
    }

    private static String pem(String label, byte[] der) {
        return "-----BEGIN " + label + "-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(der)
                + "\n-----END " + label + "-----\n";
    }
}
