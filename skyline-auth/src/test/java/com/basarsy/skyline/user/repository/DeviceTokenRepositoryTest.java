package com.basarsy.skyline.user.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.basarsy.skyline.common.config.JpaAuditingConfig;
import com.basarsy.skyline.user.entity.DeviceToken;
import com.basarsy.skyline.user.entity.User;
import com.basarsy.skyline.user.entity.UserRole;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** The known-device statements against PostgreSQL with the Flyway schema. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JpaAuditingConfig.class)
@Testcontainers
class DeviceTokenRepositoryTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final LocalDateTime NOW = LocalDateTime.of(2030, 6, 1, 9, 0);

    @Autowired
    private UserRepository users;

    @Autowired
    private DeviceTokenRepository devices;

    @Test
    void aTokenAllowsTenFailedAttemptsAndIsRevokedAfterTheTenth() {
        DeviceToken token = device(user(), NOW);

        for (int i = 1; i <= 10; i++) {
            assertThat(devices.claimLoginAttempt(token.getId(), 10)).as("attempt %d", i).isEqualTo(1);
            if (i < 10) {
                assertThat(devices.revokeIfExhausted(token.getId(), 10)).isZero();
            }
        }
        assertThat(devices.claimLoginAttempt(token.getId(), 10)).as("no eleventh").isZero();
        assertThat(devices.revokeIfExhausted(token.getId(), 10)).isEqualTo(1);
        assertThat(devices.findById(token.getId())).isEmpty();
    }

    @Test
    void rotatingATokenReplacesItsValueAndStartsItsCountAgain() {
        DeviceToken token = device(user(), NOW);
        devices.claimLoginAttempt(token.getId(), 10);

        assertThat(devices.rotate(token.getId(), DeviceToken.hash("next"), NOW.plusDays(3))).isEqualTo(1);

        assertThat(devices.findByTokenHash(token.getTokenHash())).isEmpty();
        DeviceToken rotated = devices.findByTokenHash(DeviceToken.hash("next")).orElseThrow();
        assertThat(rotated.getId()).isEqualTo(token.getId());
        assertThat(rotated.getCreatedAt()).isEqualTo(NOW);
        assertThat(rotated.getLastUsedAt()).isEqualTo(NOW.plusDays(3));
        assertThat(rotated.getFailedLogins()).isZero();
    }

    @Test
    void onlyTheMostRecentlyUsedTokensOfAUserAreKept() {
        UUID owner = user();
        UUID other = user();
        DeviceToken oldest = device(owner, NOW);
        DeviceToken older = device(owner, NOW.plusMinutes(1));
        DeviceToken newer = device(owner, NOW.plusMinutes(2));
        DeviceToken newest = device(owner, NOW.plusMinutes(3));
        DeviceToken someoneElses = device(other, NOW.minusDays(1));

        assertThat(devices.keepNewest(owner, 2)).isEqualTo(2);

        assertThat(devices.findAllById(List.of(oldest.getId(), older.getId()))).isEmpty();
        assertThat(devices.findAllById(List.of(newer.getId(), newest.getId(), someoneElses.getId())))
                .hasSize(3);
    }

    @Test
    void tokensUnusedSinceTheCutoffAreDeleted() {
        UUID owner = user();
        DeviceToken unused = device(owner, NOW.minusDays(91));
        DeviceToken atTheCutoff = device(owner, NOW.minusDays(90));
        DeviceToken recent = device(owner, NOW.minusDays(1));

        assertThat(devices.deleteUnusedSince(NOW.minusDays(90))).isEqualTo(2);

        assertThat(devices.findById(unused.getId())).isEmpty();
        assertThat(devices.findById(atTheCutoff.getId())).isEmpty();
        assertThat(devices.findById(recent.getId())).isPresent();
    }

    private DeviceToken device(UUID userId, LocalDateTime usedAt) {
        return devices.saveAndFlush(
                new DeviceToken(UUID.randomUUID(), userId, DeviceToken.hash(UUID.randomUUID().toString()), usedAt));
    }

    private UUID user() {
        User user = new User();
        user.setEmail(UUID.randomUUID() + "@test.local");
        user.setPasswordHash("hash");
        user.setRole(UserRole.PASSENGER);
        return users.saveAndFlush(user).getId();
    }
}
