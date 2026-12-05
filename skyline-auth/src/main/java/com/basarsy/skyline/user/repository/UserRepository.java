package com.basarsy.skyline.user.repository;

import com.basarsy.skyline.user.entity.User;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<User, UUID>, JpaSpecificationExecutor<User> {

    Optional<User> findByEmail(String email);

    boolean existsByEmail(String email);

    /**
     * Claims one login attempt before its password is checked: refused (returns 0) while the account is held off
     * at {@code now}, otherwise counted as a failure (returns 1) until a success clears it. The first
     * {@code freeFailures} in a row are free; each further one holds the account off for 1, 2, 4, ... seconds, at
     * most {@code maxDelaySeconds}. One statement, so however many attempts arrive at once, only one is checked per
     * window. Native: JPQL can't add a computed number of seconds to a timestamp. (The exponent is bounded so a long
     * run of failures can't overflow it.)
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(nativeQuery = true, value = """
            UPDATE users
            SET locked_until = CASE WHEN failed_logins + 1 > :freeFailures
                    THEN CAST(:now AS TIMESTAMP) + make_interval(secs => LEAST(:maxDelaySeconds,
                            power(2, LEAST(failed_logins - :freeFailures, 30))))
                    ELSE NULL END,
                failed_logins = failed_logins + 1,
                updated_at = :now
            WHERE id = :id AND (locked_until IS NULL OR locked_until <= :now)
            """)
    int claimLoginAttempt(@Param("id") UUID id, @Param("freeFailures") int freeFailures,
            @Param("maxDelaySeconds") long maxDelaySeconds, @Param("now") LocalDateTime now);

    /** A successful login: the attempts it claimed are given back, and any delay is cleared. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE User u SET u.failedLogins = 0, u.lockedUntil = null, u.updatedAt = :now WHERE u.id = :id")
    int clearFailedLogins(@Param("id") UUID id, @Param("now") LocalDateTime now);
}
