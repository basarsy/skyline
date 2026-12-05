package com.basarsy.skyline.common.security;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class SecretPropertiesValidationTest {

    private static final String STRONG = "0123456789abcdef0123456789abcdef";

    /**
     * TEST ONLY: a 1024-bit RSA public key, too short on purpose, so the test proves such a key is refused. A fixed
     * value rather than one generated here: nothing in this code base ever creates a key under 2048 bits.
     */
    private static final String TOO_SHORT_PUBLIC_KEY_PEM = "-----BEGIN PUBLIC KEY-----\n"
            + "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQD0UP9d/HReW3iq//NKGHIGe2Ov\n"
            + "QNuxmeaWZxZ80eQOjoXDnggEuLPl3W3nWcxobKnCqxD088WRQJ6ATIt1rj2UNoSI\n"
            + "bOheys8lht/Xwejeucvmk86IZ337DdeWGne5JYtx8288/t1udcwmsVkxkibLFame\n"
            + "4F7Q299QJK4Y65mrlwIDAQAB\n"
            + "-----END PUBLIC KEY-----\n";

    @Test
    void jwtPublicKeyIsRequiredAndMustBeAnRsaPublicKeyOfAtLeast2048Bits() {
        assertThatThrownBy(() -> new JwtProperties(null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_PUBLIC_KEY");
        assertThatThrownBy(() -> new JwtProperties("  ")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new JwtProperties("not a key")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new JwtProperties("-----BEGIN PUBLIC KEY-----bm9wZQ==-----END PUBLIC KEY-----"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new JwtProperties(TestJwtKeys.PRIVATE_KEY_PEM))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new JwtProperties(TOO_SHORT_PUBLIC_KEY_PEM))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("2048");
        assertThatCode(() -> new JwtProperties(TestJwtKeys.PUBLIC_KEY_PEM)).doesNotThrowAnyException();
        assertThatCode(() -> new JwtProperties(TestJwtKeys.pem(TestJwtKeys.publicKey())))
                .doesNotThrowAnyException();
    }

    @Test
    void internalApiKeyIsRequiredAndMustBeLongEnough() {
        assertThatThrownBy(() -> new InternalServiceProperties(null)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new InternalServiceProperties("")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new InternalServiceProperties("short")).isInstanceOf(IllegalStateException.class);
        assertThatCode(() -> new InternalServiceProperties(STRONG)).doesNotThrowAnyException();
    }
}
