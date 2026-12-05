package com.basarsy.skyline.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.basarsy.skyline.common.config.JpaAuditingConfig;
import com.basarsy.skyline.common.exception.SkylineException;
import com.basarsy.skyline.common.security.JwtProperties;
import com.basarsy.skyline.common.security.JwtService;
import com.basarsy.skyline.common.security.TestJwtKeys;
import com.basarsy.skyline.user.config.JwtSigningProperties;
import com.basarsy.skyline.user.config.RefreshTokenProperties;
import com.basarsy.skyline.user.dto.AuthResponse;
import com.basarsy.skyline.user.dto.LoginRequest;
import com.basarsy.skyline.user.entity.DeviceToken;
import com.basarsy.skyline.user.entity.User;
import com.basarsy.skyline.user.entity.UserRole;
import com.basarsy.skyline.user.repository.DeviceTokenRepository;
import com.basarsy.skyline.user.repository.RefreshTokenRepository;
import com.basarsy.skyline.user.repository.UserRepository;
import com.basarsy.skyline.user.security.JwtSigner;
import com.basarsy.skyline.user.security.SkylineUserDetailsService;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Login with the progressive delay and known devices, through the real repositories, password check and PostgreSQL
 * schema, with a clock the tests move.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JpaAuditingConfig.class)
@Testcontainers
class LoginThrottleTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final String PASSWORD = "the-right-password";
    private static final String WRONG = "a-wrong-password";

    private final MutableClock clock = new MutableClock(Instant.parse("2030-06-01T09:00:00Z"));
    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder(4);

    @Autowired
    private UserRepository users;

    @Autowired
    private DeviceTokenRepository devices;

    @Autowired
    private RefreshTokenRepository refreshTokens;

    private AuthServiceImpl authService;
    private String owner;
    private String other;

    @BeforeEach
    void setUp() {
        var userDetailsService = new SkylineUserDetailsService(users);
        var provider = new DaoAuthenticationProvider(userDetailsService);
        provider.setPasswordEncoder(passwordEncoder);
        var jwtProperties = new JwtProperties(TestJwtKeys.PUBLIC_KEY_PEM);
        var jwtSigner = new JwtSigner(jwtProperties,
                new JwtSigningProperties(TestJwtKeys.PRIVATE_KEY_PEM, 60_000, 600_000));
        authService = new AuthServiceImpl(users, passwordEncoder, new ProviderManager(provider),
                new JwtService(jwtProperties), jwtSigner,
                userDetailsService, refreshTokens, devices, new RefreshTokenProperties(Duration.ofSeconds(30)), clock);
        owner = account("owner");
        other = account("other");
    }

    @Test
    void fiveFailuresAreFreeThenTheAccountIsHeldOffLongerAfterEachFurtherOne() {
        for (int i = 0; i < 5; i++) {
            assertRefused(() -> login(owner, WRONG, null));
        }
        for (long delay : new long[] {1, 2, 4, 8, 16, 30, 30}) {
            assertRefused(() -> login(owner, WRONG, null)); // checked, and opens the next window
            clock.advance(Duration.ofSeconds(delay).minusMillis(1));
            assertRefused(() -> login(owner, PASSWORD, null)); // the right password, still held off
            clock.advance(Duration.ofMillis(1));
        }

        assertThat(login(owner, PASSWORD, null).accessToken()).isNotBlank();
        assertThat(users.findByEmail(owner).orElseThrow().getFailedLogins()).as("reset").isZero();
    }

    @Test
    void theOwnersDeviceTokenGetsTheRightPasswordInWhileOthersAreHeldOff() {
        String token = login(owner, PASSWORD, null).deviceToken();
        holdOff(owner);
        assertRefused(() -> login(owner, PASSWORD, null));

        AuthResponse response = login(owner, PASSWORD, token);

        assertThat(response.accessToken()).isNotBlank();
        assertThat(response.deviceToken()).isNotBlank().isNotEqualTo(token);
    }

    @Test
    void aDeviceTokenStillNeedsTheRightPassword() {
        String token = login(owner, PASSWORD, null).deviceToken();
        holdOff(owner);

        assertRefused(() -> login(owner, WRONG, token));
    }

    @Test
    void anotherAccountsDeviceTokenDoesNotSkipTheDelay() {
        String othersToken = login(other, PASSWORD, null).deviceToken();
        holdOff(owner);

        assertRefused(() -> login(owner, PASSWORD, othersToken));
    }

    @Test
    void aDeviceTokenUnusedFor90DaysDoesNotSkipTheDelay() {
        String token = login(owner, PASSWORD, null).deviceToken();
        clock.advance(Duration.ofDays(90));
        holdOff(owner);

        assertRefused(() -> login(owner, PASSWORD, token));
    }

    @Test
    void failuresWithADeviceTokenDontCountForTheAccountAndTheTenthRevokesTheToken() {
        String token = login(owner, PASSWORD, null).deviceToken();
        for (int i = 0; i < 9; i++) {
            assertRefused(() -> login(owner, WRONG, token));
        }
        assertThat(users.findByEmail(owner).orElseThrow().getFailedLogins()).isZero();
        assertThat(devices.findByTokenHash(DeviceToken.hash(token))).isPresent();

        assertRefused(() -> login(owner, WRONG, token));

        assertThat(devices.findByTokenHash(DeviceToken.hash(token))).as("revoked").isEmpty();
        assertRefused(() -> login(owner, WRONG, token));
        assertThat(users.findByEmail(owner).orElseThrow().getFailedLogins()).as("now an unknown client").isEqualTo(1);
    }

    @Test
    void theDeviceTokenIsReturnedOnLoginAndStoredOnlyAsItsHash() {
        String token = login(owner, PASSWORD, null).deviceToken();

        assertThat(Base64.getUrlDecoder().decode(token)).hasSize(32);
        List<DeviceToken> stored = devicesOf(owner);
        assertThat(stored).singleElement().satisfies(device -> {
            assertThat(device.getTokenHash()).isEqualTo(DeviceToken.hash(token)).isNotEqualTo(token).hasSize(64);
            assertThat(device.getLastUsedAt()).isEqualTo(device.getCreatedAt());
        });
    }

    @Test
    void aKnownDeviceKeepsOneTokenThatChangesOnEveryLogin() {
        String first = login(owner, PASSWORD, null).deviceToken();
        clock.advance(Duration.ofDays(1));

        String second = login(owner, PASSWORD, first).deviceToken();

        assertThat(devicesOf(owner)).singleElement()
                .satisfies(device -> assertThat(device.getTokenHash()).isEqualTo(DeviceToken.hash(second)));
        holdOff(owner);
        assertRefused(() -> login(owner, PASSWORD, first));
        assertThat(login(owner, PASSWORD, second).accessToken()).isNotBlank();
    }

    @Test
    void onlyTheNewest20DevicesOfAnAccountAreKept() {
        String oldest = login(owner, PASSWORD, null).deviceToken();
        for (int i = 0; i < 20; i++) {
            clock.advance(Duration.ofSeconds(1));
            login(owner, PASSWORD, null);
        }

        assertThat(devicesOf(owner)).hasSize(20);
        assertThat(devices.findByTokenHash(DeviceToken.hash(oldest))).isEmpty();
    }

    /** Uses up the free failures and opens a window, from an unknown client. */
    private void holdOff(String email) {
        for (int i = 0; i < 6; i++) {
            assertRefused(() -> login(email, WRONG, null));
        }
    }

    private AuthResponse login(String email, String password, String deviceToken) {
        return authService.login(new LoginRequest(email, password, deviceToken));
    }

    private List<DeviceToken> devicesOf(String email) {
        UUID id = users.findByEmail(email).orElseThrow().getId();
        return devices.findAll().stream().filter(device -> device.getUserId().equals(id)).toList();
    }

    private String account(String name) {
        User user = new User();
        user.setEmail(name + "-" + UUID.randomUUID() + "@test.local");
        user.setPasswordHash(passwordEncoder.encode(PASSWORD));
        user.setRole(UserRole.PASSENGER);
        return users.saveAndFlush(user).getEmail();
    }

    private static void assertRefused(ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(SkylineException.class, ex -> {
            assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
            assertThat(ex.getMessage()).isEqualTo("Invalid email or password");
        });
    }
}
