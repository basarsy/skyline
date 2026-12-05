package com.basarsy.skyline.user.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.basarsy.skyline.common.config.JpaAuditingConfig;
import com.basarsy.skyline.user.entity.User;
import com.basarsy.skyline.user.entity.UserRole;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** The login-throttle statements against PostgreSQL with the Flyway schema. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JpaAuditingConfig.class)
@Testcontainers
class UserRepositoryTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final LocalDateTime NOW = LocalDateTime.of(2030, 6, 1, 9, 0);
    private static final int FREE = 5;
    private static final long MAX_DELAY_SECONDS = 30;

    @Autowired
    private UserRepository users;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void fiveFailuresAreFreeThenEachFurtherOneHoldsOffTheNextAttemptLonger() {
        UUID id = user().getId();

        for (int i = 1; i <= FREE; i++) {
            assertThat(claim(id, NOW)).isEqualTo(1);
            assertThat(reload(id).getFailedLogins()).isEqualTo(i);
            assertThat(reload(id).getLockedUntil()).as("free failure %d", i).isNull();
        }
        LocalDateTime at = NOW;
        for (long delay : new long[] {1, 2, 4, 8, 16, 30, 30}) {
            assertThat(claim(id, at)).as("the first attempt after the last window").isEqualTo(1);
            LocalDateTime next = at.plusSeconds(delay);
            assertThat(reload(id).getLockedUntil()).isEqualTo(next);
            assertThat(claim(id, at)).as("refused at the start of the %ds window", delay).isZero();
            assertThat(claim(id, next.minusNanos(1_000))).as("refused at the end of the %ds window", delay).isZero();
            at = next;
        }
        assertThat(reload(id).getFailedLogins()).as("refused attempts aren't counted").isEqualTo(FREE + 7);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void parallelAttemptsGetNoMoreChecksThanTheFreeOnesAndOnePerWindow() throws Exception {
        UUID id = user().getId();
        var transaction = new TransactionTemplate(transactionManager);
        var start = new CountDownLatch(1);

        int allowed = 0;
        try (var pool = Executors.newFixedThreadPool(20)) {
            List<Future<Integer>> attempts = IntStream.range(0, 20).mapToObj(i -> pool.submit(() -> {
                start.await();
                return transaction.execute(status -> claim(id, NOW));
            })).toList();
            start.countDown();
            for (Future<Integer> attempt : attempts) {
                allowed += attempt.get();
            }
        }

        assertThat(allowed).as("five free attempts and the one that opened the window").isEqualTo(FREE + 1);
        assertThat(reload(id).getLockedUntil()).isEqualTo(NOW.plusSeconds(1));
    }

    @Test
    void aSuccessfulLoginClearsTheCountAndTheWindow() {
        UUID id = user().getId();
        for (int i = 0; i <= FREE; i++) {
            claim(id, NOW);
        }

        users.clearFailedLogins(id, NOW);

        assertThat(reload(id).getLockedUntil()).isNull();
        assertThat(reload(id).getFailedLogins()).isZero();
    }

    private int claim(UUID id, LocalDateTime now) {
        return users.claimLoginAttempt(id, FREE, MAX_DELAY_SECONDS, now);
    }

    private User user() {
        User user = new User();
        user.setEmail(UUID.randomUUID() + "@test.local");
        user.setPasswordHash("hash");
        user.setRole(UserRole.PASSENGER);
        return users.saveAndFlush(user);
    }

    private User reload(UUID id) {
        return users.findById(id).orElseThrow();
    }
}
