package com.basarsy.skyline.user.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.basarsy.skyline.common.security.JwtProperties;
import com.basarsy.skyline.common.security.JwtService;
import com.basarsy.skyline.common.security.TestJwtKeys;
import com.basarsy.skyline.user.config.JwtSigningConfig;
import com.basarsy.skyline.user.config.JwtSigningProperties;
import com.basarsy.skyline.user.entity.User;
import com.basarsy.skyline.user.entity.UserRole;
import io.jsonwebtoken.Jwts;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

class JwtSignerTest {

    private static final JwtProperties PUBLIC = new JwtProperties(TestJwtKeys.PUBLIC_KEY_PEM);

    private final JwtSigner signer =
            new JwtSigner(PUBLIC, new JwtSigningProperties(TestJwtKeys.PRIVATE_KEY_PEM, 60_000, 600_000));
    private final JwtService jwtService = new JwtService(PUBLIC);
    private final SkylineUserDetails user = user();

    @Test
    void anAccessTokenIsRs256FromSkylineAuthForSkylineAndCarriesTheUserAndRoles() {
        var token = signer.generateAccessToken(user);

        assertThat(jwtService.isAccessToken(token)).isTrue();
        assertThat(jwtService.extractUserId(token)).isEqualTo(user.getId());
        assertThat(jwtService.extractUsername(token)).isEqualTo("pax@skyline.test");
        assertThat(jwtService.extractAuthorities(token)).extracting(Object::toString).containsExactly("ROLE_ADMIN");
        var jws = Jwts.parser().verifyWith(TestJwtKeys.publicKey()).build().parseSignedClaims(token);
        assertThat(jws.getHeader().getAlgorithm()).isEqualTo("RS256");
        assertThat(jws.getPayload().getIssuer()).isEqualTo("skyline-auth");
        assertThat(jws.getPayload().getAudience()).containsExactly("skyline");
    }

    @Test
    void aRefreshTokenCarriesItsIdAndIsNoAccessToken() {
        var tokenId = UUID.randomUUID();
        var token = signer.generateRefreshToken(user, tokenId);

        assertThat(jwtService.refreshTokenId(token)).contains(tokenId);
        assertThat(jwtService.isAccessToken(token)).isFalse();
        assertThat(signer.refreshTokenExpiry()).isEqualTo(Duration.ofMinutes(10));
        assertThat(signer.accessTokenExpirySeconds()).isEqualTo(60);
    }

    @Test
    void thePrivateKeyIsRequiredAndMustBeAPkcs8RsaPrivateKey() {
        assertThatThrownBy(() -> new JwtSigningProperties(null, 1, 1)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_PRIVATE_KEY");
        assertThatThrownBy(() -> new JwtSigningProperties(" ", 1, 1)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new JwtSigningProperties("not a key", 1, 1))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new JwtSigningProperties(TestJwtKeys.PUBLIC_KEY_PEM, 1, 1))
                .isInstanceOf(IllegalStateException.class);
        assertThatCode(() -> new JwtSigningProperties(TestJwtKeys.PRIVATE_KEY_PEM, 1, 1))
                .doesNotThrowAnyException();
    }

    @Configuration
    @EnableConfigurationProperties(JwtProperties.class)
    @Import(JwtSigningConfig.class)
    static class Signing {}

    @Test
    void skylineAuthStartsWithAMatchingKeyPair() {
        contextWith(TestJwtKeys.PRIVATE_KEY_PEM)
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(JwtSigner.class));
    }

    @Test
    void skylineAuthDoesNotStartWhenItsPrivateKeyDoesNotMatchThePublicKey() {
        contextWith(TestJwtKeys.pem(TestJwtKeys.otherKeyPair().getPrivate()))
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().rootCause().hasMessageContaining("does not match"));
    }

    @Test
    void skylineAuthDoesNotStartWithoutItsPrivateKey() {
        new ApplicationContextRunner().withUserConfiguration(Signing.class)
                .withPropertyValues("jwt.public-key=" + TestJwtKeys.PUBLIC_KEY_PEM)
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().rootCause().hasMessageContaining("JWT_PRIVATE_KEY"));
    }

    private static ApplicationContextRunner contextWith(String privateKey) {
        return new ApplicationContextRunner().withUserConfiguration(Signing.class)
                .withPropertyValues("jwt.public-key=" + TestJwtKeys.PUBLIC_KEY_PEM, "jwt.private-key=" + privateKey);
    }

    private static SkylineUserDetails user() {
        var user = new User();
        user.setId(UUID.randomUUID());
        user.setEmail("pax@skyline.test");
        user.setPasswordHash("hash");
        user.setRole(UserRole.ADMIN);
        user.setEnabled(true);
        return new SkylineUserDetails(user);
    }
}
