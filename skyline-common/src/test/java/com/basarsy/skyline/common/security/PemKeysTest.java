package com.basarsy.skyline.common.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** However the PEM reached the environment, its line breaks don't matter. */
class PemKeysTest {

    private static final String MULTI_LINE = TestJwtKeys.pem(TestJwtKeys.publicKey());

    @Test
    void aPemWithWindowsLineEndingsReadsTheSame() {
        assertThat(PemKeys.rsaPublicKey(MULTI_LINE.replace("\n", "\r\n"))).isEqualTo(TestJwtKeys.publicKey());
    }

    @Test
    void aPemIndentedWithTabsReadsTheSame() {
        assertThat(PemKeys.rsaPublicKey(MULTI_LINE.replace("\n", "\n\t"))).isEqualTo(TestJwtKeys.publicKey());
    }

    @Test
    void aPemWithLiteralBackslashNsReadsTheSame() {
        assertThat(PemKeys.rsaPublicKey(MULTI_LINE.replace("\n", "\\n"))).isEqualTo(TestJwtKeys.publicKey());
        assertThat(PemKeys.rsaPrivateKey(TestJwtKeys.pem(TestJwtKeys.privateKey()).replace("\n", "\\n")))
                .isEqualTo(TestJwtKeys.privateKey());
    }
}
