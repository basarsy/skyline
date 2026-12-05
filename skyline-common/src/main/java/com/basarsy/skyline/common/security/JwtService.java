package com.basarsy.skyline.common.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.stereotype.Service;

/**
 * Reads the tokens skyline-auth issues. It only verifies, with the RS256 public key: signing needs the private
 * key, which only skyline-auth has (its {@code JwtSigner}). A token counts only if skyline-auth issued it for
 * Skyline ({@code iss} and {@code aud}); anything else, an HS256 token signed with the old shared secret
 * included, is rejected.
 */
@Service
public class JwtService {

    public static final String ISSUER = "skyline-auth";
    public static final String AUDIENCE = "skyline";
    public static final String TOKEN_TYPE_CLAIM = "type";
    public static final String ACCESS_TOKEN_TYPE = "access";
    public static final String REFRESH_TOKEN_TYPE = "refresh";
    public static final String USER_ID_CLAIM = "userId";
    public static final String ROLES_CLAIM = "roles";

    private final JwtParser parser;

    public JwtService(JwtProperties jwtProperties) {
        this.parser = Jwts.parser()
                // RS256 only, what skyline-auth signs with: no other algorithm the RSA key could also verify.
                .sig().clear().add(Jwts.SIG.RS256).and()
                .verifyWith(jwtProperties.verificationKey())
                .requireIssuer(ISSUER)
                .requireAudience(AUDIENCE)
                .build();
    }

    public String extractUsername(String token) {
        return parseClaims(token).getSubject();
    }

    /**
     * The {@code jti} of a valid refresh token (one signature check), or empty for anything else: an access token, a
     * forged, malformed or expired token, or a refresh token without a UUID {@code jti}.
     */
    public Optional<UUID> refreshTokenId(String token) {
        try {
            Claims claims = parseClaims(token);
            if (!REFRESH_TOKEN_TYPE.equals(claims.get(TOKEN_TYPE_CLAIM, String.class)) || claims.getId() == null) {
                return Optional.empty();
            }
            return Optional.of(UUID.fromString(claims.getId()));
        } catch (InvalidTokenException | IllegalArgumentException ex) {
            return Optional.empty();
        }
    }

    public UUID extractUserId(String token) {
        String userId = parseClaims(token).get(USER_ID_CLAIM, String.class);
        return userId != null ? UUID.fromString(userId) : null;
    }

    public Collection<? extends GrantedAuthority> extractAuthorities(String token) {
        List<?> roles = parseClaims(token).get(ROLES_CLAIM, List.class);
        if (roles == null) return List.of();
        return roles.stream()
                .map(role -> new SimpleGrantedAuthority(role.toString()))
                .toList();
    }

    public boolean isAccessToken(String token) {
        return ACCESS_TOKEN_TYPE.equals(parseClaims(token).get(TOKEN_TYPE_CLAIM, String.class));
    }

    public boolean isTokenValid(String token) {
        try {
            return !isTokenExpired(token);
        } catch (Exception e) {
            return false;
        }
    }

    private Claims parseClaims(String token) {
        try {
            return parser.parseSignedClaims(token).getPayload();
        } catch (JwtException | IllegalArgumentException ex) {
            throw new InvalidTokenException("Invalid or expired token", ex);
        }
    }

    private boolean isTokenExpired(String token) {
        return parseClaims(token).getExpiration().before(new Date());
    }
}
