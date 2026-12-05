package com.basarsy.skyline.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

class JwtServiceTest {

    private static final UUID USER_ID = UUID.randomUUID();
    private static final SkylineUserDetails USER = new SkylineUserDetails(USER_ID, "pax@skyline.test", null,
            List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));

    private final JwtService jwtService = new JwtService(new JwtProperties(TestJwtKeys.PUBLIC_KEY_PEM));

    @Test
    void anAccessTokenFromSkylineAuthIsReadWithItsUserAndRoles() {
        var token = TestJwtTokens.accessToken(USER);

        assertThat(jwtService.isAccessToken(token)).isTrue();
        assertThat(jwtService.isTokenValid(token)).isTrue();
        assertThat(jwtService.extractUsername(token)).isEqualTo("pax@skyline.test");
        assertThat(jwtService.extractUserId(token)).isEqualTo(USER_ID);
        assertThat(jwtService.extractAuthorities(token)).extracting(Object::toString).containsExactly("ROLE_ADMIN");
    }

    @Test
    void aTokenSignedByAnotherKeyIsRejected() {
        var token = TestJwtTokens.accessTokenBuilder(USER)
                .signWith(TestJwtKeys.otherKeyPair().getPrivate())
                .compact();

        assertRejected(token);
    }

    @Test
    void aTokenFromAnotherIssuerIsRejected() {
        assertRejected(TestJwtTokens.accessTokenBuilder(USER).issuer("someone-else").compact());
    }

    @Test
    void aTokenWithoutAnIssuerIsRejected() {
        assertRejected(TestJwtTokens.accessTokenBuilder(USER).issuer(null).compact());
    }

    @Test
    void aTokenForAnotherAudienceIsRejected() {
        assertRejected(TestJwtTokens.accessTokenBuilder(USER).audience().single("another-system").compact());
    }

    @Test
    void aTokenWithoutAnAudienceIsRejected() {
        var token = TestJwtTokens.accessTokenBuilder(USER).claim("aud", null).compact();

        assertRejected(token);
    }

    @Test
    void anHs256TokenSignedWithTheOldSharedSecretIsRejected() {
        var oldSecret = Keys.hmacShaKeyFor(
                "test-secret-key-at-least-32-characters-long".getBytes(StandardCharsets.UTF_8));
        var token = TestJwtTokens.accessTokenBuilder(USER).signWith(oldSecret, Jwts.SIG.HS256).compact();

        assertRejected(token);
    }

    @Test
    void aTokenSignedWithSkylineAuthsKeyButNotWithRs256IsRejected() {
        assertRejected(TestJwtTokens.accessTokenBuilder(USER)
                .signWith(TestJwtKeys.privateKey(), Jwts.SIG.RS512).compact());
        assertRejected(TestJwtTokens.accessTokenBuilder(USER)
                .signWith(TestJwtKeys.privateKey(), Jwts.SIG.PS256).compact());
    }

    @Test
    void anUnsignedTokenIsRejected() {
        var token = Jwts.builder()
                .subject("pax@skyline.test")
                .issuer(JwtService.ISSUER)
                .audience().add(JwtService.AUDIENCE).and()
                .claim(JwtService.TOKEN_TYPE_CLAIM, JwtService.ACCESS_TOKEN_TYPE)
                .compact();

        assertRejected(token);
    }

    @Test
    void aRefreshTokenIsNotAnAccessToken() {
        var token = TestJwtTokens.accessTokenBuilder(USER)
                .claim(JwtService.TOKEN_TYPE_CLAIM, "refresh")
                .id(UUID.randomUUID().toString())
                .compact();

        assertThat(jwtService.isAccessToken(token)).isFalse();
        assertThat(jwtService.refreshTokenId(token)).isPresent();
        assertThat(jwtService.refreshTokenId(TestJwtTokens.accessToken(USER))).isEmpty();
    }

    private void assertRejected(String token) {
        assertThatThrownBy(() -> jwtService.isAccessToken(token)).isInstanceOf(InvalidTokenException.class);
        assertThat(jwtService.isTokenValid(token)).isFalse();
        assertThat(jwtService.refreshTokenId(token)).isEmpty();
    }
}
