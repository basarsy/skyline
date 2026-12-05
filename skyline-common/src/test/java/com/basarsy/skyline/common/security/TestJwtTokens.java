package com.basarsy.skyline.common.security;

import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.Jwts;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

/**
 * Access tokens for tests in the services, which (unlike skyline-auth) have no signer: shaped like the ones
 * skyline-auth issues and signed with the {@link TestJwtKeys TEST ONLY} key.
 */
public final class TestJwtTokens {

    private TestJwtTokens() {}

    public static String accessToken(UserDetails user) {
        return accessTokenBuilder(user).compact();
    }

    /** A valid access token still open to change, e.g. to sign it with another key or give it another issuer. */
    public static JwtBuilder accessTokenBuilder(UserDetails user) {
        var now = Instant.now();
        var builder = Jwts.builder()
                .subject(user.getUsername())
                .issuer(JwtService.ISSUER)
                .audience().add(JwtService.AUDIENCE).and()
                .claim(JwtService.TOKEN_TYPE_CLAIM, JwtService.ACCESS_TOKEN_TYPE)
                .claim(JwtService.ROLES_CLAIM,
                        user.getAuthorities().stream().map(GrantedAuthority::getAuthority).toList())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(Duration.ofMinutes(15))))
                .signWith(TestJwtKeys.privateKey());
        if (user instanceof SkylineUserDetails skylineUser && skylineUser.getId() != null) {
            builder.claim(JwtService.USER_ID_CLAIM, skylineUser.getId().toString());
        }
        return builder;
    }
}
