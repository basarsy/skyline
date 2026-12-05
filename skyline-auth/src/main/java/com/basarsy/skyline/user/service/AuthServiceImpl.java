package com.basarsy.skyline.user.service;

import com.basarsy.skyline.common.exception.SkylineException;
import com.basarsy.skyline.common.security.JwtService;
import com.basarsy.skyline.user.config.RefreshTokenProperties;
import com.basarsy.skyline.user.dto.AuthResponse;
import com.basarsy.skyline.user.dto.LoginRequest;
import com.basarsy.skyline.user.dto.RefreshTokenRequest;
import com.basarsy.skyline.user.dto.RegisterRequest;
import com.basarsy.skyline.user.dto.UserResponse;
import com.basarsy.skyline.user.entity.DeviceToken;
import com.basarsy.skyline.user.entity.RefreshToken;
import com.basarsy.skyline.user.entity.User;
import com.basarsy.skyline.user.entity.UserRole;
import com.basarsy.skyline.user.repository.DeviceTokenRepository;
import com.basarsy.skyline.user.repository.RefreshTokenRepository;
import com.basarsy.skyline.user.repository.UserRepository;
import com.basarsy.skyline.user.security.JwtSigner;
import com.basarsy.skyline.user.security.SkylineUserDetails;
import com.basarsy.skyline.user.security.SkylineUserDetailsService;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuthServiceImpl implements AuthService {

    /**
     * The login delay. The gateway limits attempts per client IP; this stops one account being guessed at from many
     * addresses. After this many wrong passwords in a row, each further one holds the account off for 1, 2, 4, ...
     * seconds, at most MAX_LOGIN_DELAY: slow enough to stop guessing, never a lockout. And it holds off unknown
     * devices only, so someone failing on purpose with another person's email can't keep its owner out (see
     * MAX_DEVICE_FAILURES).
     */
    static final int FREE_LOGIN_FAILURES = 5;
    static final Duration MAX_LOGIN_DELAY = Duration.ofSeconds(30);

    /**
     * A login with a known device's token skips the account's delay, and its failures don't count toward it. They
     * are limited per token instead: this many wrong passwords in a row revoke the token, so a stolen one is good
     * for no more guesses than this.
     */
    static final int MAX_DEVICE_FAILURES = 10;

    /** Known devices kept per account; logging in from a new one forgets the least recently used beyond this. */
    static final int MAX_DEVICES_PER_USER = 20;

    private static final SecureRandom RANDOM = new SecureRandom();

    /**
     * A hash of nothing in particular, made by this service's own encoder (so the same cost as a real check):
     * checked against while an account is held off. Made on first use.
     */
    private volatile String timingHash;

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuthenticationManager authenticationManager;
    private final JwtService jwtService;
    private final JwtSigner jwtSigner;
    private final SkylineUserDetailsService userDetailsService;
    private final RefreshTokenRepository refreshTokenRepository;
    private final DeviceTokenRepository deviceTokenRepository;
    private final RefreshTokenProperties refreshTokenProperties;
    private final Clock clock;

    @Override
    @Transactional
    public UserResponse register(RegisterRequest request) {
        var email = request.email().trim().toLowerCase(Locale.ROOT);
        if (userRepository.existsByEmail(email)) {
            throw new SkylineException("Email is already registered", HttpStatus.CONFLICT);
        }

        var user = new User();
        user.setEmail(email);
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setRole(UserRole.PASSENGER);
        user.setEnabled(true);

        var saved = userRepository.save(user);
        return toUserResponse(saved);
    }

    @Override
    // Not rolled back on a 401: the attempt it claimed must stay counted.
    @Transactional(noRollbackFor = SkylineException.class)
    public AuthResponse login(LoginRequest request) {
        var email = request.email().trim().toLowerCase(Locale.ROOT);
        var now = LocalDateTime.now(clock);
        var account = userRepository.findByEmail(email);
        var device = knownDevice(request.deviceToken(), account, now);
        // Each attempt is claimed (counted) before its password is checked, atomically, so a burst of parallel
        // guesses can't all be checked before the delay is written: one per window. A known device's attempt was
        // claimed against its own token instead (in knownDevice), and isn't held off.
        boolean allowed = device.isPresent() || account
                .map(user -> userRepository.claimLoginAttempt(user.getId(), FREE_LOGIN_FAILURES,
                        MAX_LOGIN_DELAY.toSeconds(), now) == 1)
                .orElse(true);
        if (!allowed) {
            // Held off: the same answer as a wrong password, after a password hash's worth of work, so neither the
            // account nor its delay shows (not even in the response time). The password itself isn't checked.
            if (timingHash == null) {
                timingHash = passwordEncoder.encode(UUID.randomUUID().toString());
            }
            passwordEncoder.matches(request.password(), timingHash);
            throw invalidCredentials();
        }
        try {
            authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(email, request.password()));
        } catch (AuthenticationException ex) {
            device.ifPresent(token -> deviceTokenRepository.revokeIfExhausted(token.getId(), MAX_DEVICE_FAILURES));
            // Bad password, unknown user and disabled account all get the same answer (no account enumeration).
            // BadCredentialsException alone let DisabledException escape.
            throw invalidCredentials();
        }
        account.ifPresent(user -> userRepository.clearFailedLogins(user.getId(), now));

        var userDetails = userDetailsService.loadUserByUsername(email);
        var deviceToken = rememberDevice(userDetails.getId(), device, now);
        // A login starts a new token family.
        return issueTokens(userDetails, UUID.randomUUID(), now, deviceToken);
    }

    /**
     * The known device this attempt comes from: the presented token is one of this account's, recently used, and
     * still has attempts left, one of which this claims (atomically, like the account's). Empty for anything else,
     * which then counts as an unknown device. The token is looked up even when the account doesn't exist, so the
     * query doesn't tell them apart.
     */
    private Optional<DeviceToken> knownDevice(String presented, Optional<User> account, LocalDateTime now) {
        if (presented == null || presented.isBlank()) {
            return Optional.empty();
        }
        var userId = account.map(User::getId).orElse(null);
        return deviceTokenRepository.findByTokenHash(DeviceToken.hash(presented))
                .filter(token -> token.getUserId().equals(userId) && token.isUsableAt(now))
                .filter(token -> deviceTokenRepository.claimLoginAttempt(token.getId(), MAX_DEVICE_FAILURES) == 1);
    }

    /**
     * A new device token for the browser that just logged in: a known device's row takes it in place of the one it
     * sent, anything else becomes a new known device. Only its hash is stored.
     */
    private String rememberDevice(UUID userId, Optional<DeviceToken> known, LocalDateTime now) {
        var bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        var token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        var hash = DeviceToken.hash(token);
        // 0 if the row was deleted meanwhile (cleanup, or pushed out by a newer device).
        boolean rotated = known.map(device -> deviceTokenRepository.rotate(device.getId(), hash, now) == 1)
                .orElse(false);
        if (!rotated) {
            deviceTokenRepository.save(new DeviceToken(UUID.randomUUID(), userId, hash, now));
            // A client that never sends its token (a script) adds a row per login and can push a browser's token
            // out of the newest ones; that browser is then an unknown device again (at most the 30 s delay).
            deviceTokenRepository.keepNewest(userId, MAX_DEVICES_PER_USER);
        }
        return token;
    }

    private static SkylineException invalidCredentials() {
        return new SkylineException("Invalid email or password", HttpStatus.UNAUTHORIZED);
    }

    /**
     * Rotates the refresh token: the presented one is revoked and a new one is issued in the same family. Not
     * rolled back on a 401, so a theft-triggered family revocation sticks.
     */
    @Override
    @Transactional(noRollbackFor = SkylineException.class)
    public AuthResponse refresh(RefreshTokenRequest request) {
        // Empty also for tokens issued before refresh tokens were tracked (no jti).
        var stored = jwtService.refreshTokenId(request.refreshToken())
                .flatMap(refreshTokenRepository::findById)
                .orElseThrow(AuthServiceImpl::invalidRefreshToken);
        var now = LocalDateTime.now(clock);
        if (stored.getRevokedAt() != null) {
            onReuse(stored, now);
            throw invalidRefreshToken();
        }

        // Roles and the enabled flag come fresh from the database, not from the old token.
        var userDetails = userRepository.findById(stored.getUserId())
                .map(SkylineUserDetails::new)
                // A disabled account must not be able to mint new access tokens with an old refresh token.
                .filter(SkylineUserDetails::isEnabled)
                .orElseThrow(AuthServiceImpl::invalidRefreshToken);
        if (refreshTokenRepository.markReplaced(stored.getId(), now) == 0) {
            // A concurrent refresh with the same token won the race a moment ago: same as a reuse within the grace.
            throw invalidRefreshToken();
        }
        return issueTokens(userDetails, stored.getFamilyId(), now, null);
    }

    @Override
    @Transactional
    public void logout(RefreshTokenRequest request) {
        if (request == null) {
            return;
        }
        // The whole family (this login session), so a token a second tab rotated a moment ago dies too.
        jwtService.refreshTokenId(request.refreshToken())
                .flatMap(refreshTokenRepository::findById)
                .ifPresent(token -> refreshTokenRepository.revokeFamily(token.getFamilyId(), LocalDateTime.now(clock)));
    }

    /**
     * A revoked token came back. Shortly after its rotation that is a concurrent refresh (another tab); later it
     * means the token leaked, so every token of that login is revoked, the thief's included.
     */
    private void onReuse(RefreshToken token, LocalDateTime now) {
        var replacedAt = token.getReplacedAt();
        if (replacedAt == null || !replacedAt.plus(refreshTokenProperties.reuseGrace()).isBefore(now)) {
            return; // revoked by logout or an earlier reuse, or rotated within the grace window
        }
        int revoked = refreshTokenRepository.revokeFamily(token.getFamilyId(), now);
        log.warn("Refresh token reuse detected for user {}: revoked {} token(s) of family {}",
                token.getUserId(), revoked, token.getFamilyId());
    }

    /** {@code deviceToken} only on a login. */
    private AuthResponse issueTokens(SkylineUserDetails userDetails, UUID familyId, LocalDateTime now,
            String deviceToken) {
        var tokenId = UUID.randomUUID();
        refreshTokenRepository.save(new RefreshToken(
                tokenId, userDetails.getId(), familyId, now, now.plus(jwtSigner.refreshTokenExpiry())));

        var accessToken = jwtSigner.generateAccessToken(userDetails);
        var refreshToken = jwtSigner.generateRefreshToken(userDetails, tokenId);
        return new AuthResponse(accessToken, refreshToken, "Bearer", jwtSigner.accessTokenExpirySeconds(),
                deviceToken);
    }

    private static SkylineException invalidRefreshToken() {
        return new SkylineException("Invalid refresh token", HttpStatus.UNAUTHORIZED);
    }

    private UserResponse toUserResponse(User user) {
        return new UserResponse(user.getId(), user.getEmail(), user.getRole());
    }
}
