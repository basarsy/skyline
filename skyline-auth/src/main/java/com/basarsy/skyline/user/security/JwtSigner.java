package com.basarsy.skyline.user.security;

import static com.basarsy.skyline.common.security.JwtService.ACCESS_TOKEN_TYPE;
import static com.basarsy.skyline.common.security.JwtService.AUDIENCE;
import static com.basarsy.skyline.common.security.JwtService.ISSUER;
import static com.basarsy.skyline.common.security.JwtService.REFRESH_TOKEN_TYPE;
import static com.basarsy.skyline.common.security.JwtService.ROLES_CLAIM;
import static com.basarsy.skyline.common.security.JwtService.TOKEN_TYPE_CLAIM;
import static com.basarsy.skyline.common.security.JwtService.USER_ID_CLAIM;

import com.basarsy.skyline.common.security.JwtProperties;
import com.basarsy.skyline.common.security.SkylineUserDetails;
import com.basarsy.skyline.user.config.JwtSigningProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Signature;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

/**
 * Issues Skyline's tokens: RS256, from {@code skyline-auth} for {@code skyline}, which is what
 * {@link com.basarsy.skyline.common.security.JwtService} requires. Refuses to start if the private key does not
 * belong to the configured public key, since every token it signed would then be rejected everywhere.
 */
public class JwtSigner {

    private final RSAPrivateKey signingKey;
    private final JwtSigningProperties properties;

    public JwtSigner(JwtProperties jwtProperties, JwtSigningProperties properties) {
        this.properties = properties;
        this.signingKey = properties.signingKey();
        requireMatchingPair(signingKey, jwtProperties.verificationKey());
    }

    public String generateAccessToken(UserDetails userDetails) {
        Map<String, Object> claims = new HashMap<>();
        if (userDetails instanceof SkylineUserDetails skylineUserDetails) {
            claims.put(USER_ID_CLAIM, skylineUserDetails.getId().toString());
        }
        List<String> roles = userDetails.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .toList();
        claims.put(ROLES_CLAIM, roles);
        return buildToken(claims, userDetails.getUsername(), properties.accessTokenExpiryMs(), ACCESS_TOKEN_TYPE);
    }

    /**
     * A refresh token carrying {@code tokenId} as its {@code jti}, so the auth service can look it up, rotate and
     * revoke it server-side.
     */
    public String generateRefreshToken(UserDetails userDetails, UUID tokenId) {
        Map<String, Object> claims = new HashMap<>();
        claims.put(Claims.ID, tokenId.toString());
        return buildToken(claims, userDetails.getUsername(), properties.refreshTokenExpiryMs(), REFRESH_TOKEN_TYPE);
    }

    public Duration refreshTokenExpiry() {
        return Duration.ofMillis(properties.refreshTokenExpiryMs());
    }

    public long accessTokenExpirySeconds() {
        return properties.accessTokenExpiryMs() / 1000;
    }

    private String buildToken(Map<String, Object> extraClaims, String subject, long expiryMs, String tokenType) {
        var now = new Date();
        var expiry = new Date(now.getTime() + expiryMs);

        Map<String, Object> claims = new HashMap<>(extraClaims);
        claims.put(TOKEN_TYPE_CLAIM, tokenType);

        return Jwts.builder()
                .claims(claims)
                .subject(subject)
                .issuer(ISSUER)
                .audience().add(AUDIENCE).and()
                .issuedAt(now)
                .expiration(expiry)
                .signWith(signingKey, Jwts.SIG.RS256)
                .compact();
    }

    private static void requireMatchingPair(RSAPrivateKey privateKey, RSAPublicKey publicKey) {
        var probe = "skyline-auth key pair check".getBytes(StandardCharsets.UTF_8);
        try {
            var signer = Signature.getInstance("SHA256withRSA");
            signer.initSign(privateKey);
            signer.update(probe);
            var signature = signer.sign();
            var verifier = Signature.getInstance("SHA256withRSA");
            verifier.initVerify(publicKey);
            verifier.update(probe);
            if (verifier.verify(signature)) {
                return;
            }
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Could not check the JWT key pair", ex);
        }
        throw new IllegalStateException(
                "jwt.private-key (JWT_PRIVATE_KEY) does not match jwt.public-key (JWT_PUBLIC_KEY): "
                        + "the services could not verify the tokens it signs.");
    }
}
