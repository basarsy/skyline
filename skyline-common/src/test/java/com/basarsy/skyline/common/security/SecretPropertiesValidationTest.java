package com.basarsy.skyline.common.security;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.KeyPairGenerator;
import org.junit.jupiter.api.Test;

class SecretPropertiesValidationTest {

    private static final String STRONG = "0123456789abcdef0123456789abcdef";

    @Test
    void jwtPublicKeyIsRequiredAndMustBeAnRsaPublicKeyOfAtLeast2048Bits() throws Exception {
        var weak = KeyPairGenerator.getInstance("RSA");
        weak.initialize(1024);

        assertThatThrownBy(() -> new JwtProperties(null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_PUBLIC_KEY");
        assertThatThrownBy(() -> new JwtProperties("  ")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new JwtProperties("not a key")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new JwtProperties("-----BEGIN PUBLIC KEY-----bm9wZQ==-----END PUBLIC KEY-----"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new JwtProperties(TestJwtKeys.PRIVATE_KEY_PEM))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new JwtProperties(TestJwtKeys.pem(weak.generateKeyPair().getPublic())))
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
