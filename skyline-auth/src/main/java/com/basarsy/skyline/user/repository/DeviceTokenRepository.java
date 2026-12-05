package com.basarsy.skyline.user.repository;

import com.basarsy.skyline.user.entity.DeviceToken;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DeviceTokenRepository extends JpaRepository<DeviceToken, UUID> {

    Optional<DeviceToken> findByTokenHash(String tokenHash);

    /**
     * Claims one login attempt with this token before its password is checked, counted as a failure until a success
     * replaces the token. One statement, so parallel attempts with one token get at most {@code maxFailures} checks.
     * Returns 0 when the token has used them all.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE DeviceToken d SET d.failedLogins = d.failedLogins + 1 WHERE d.id = :id AND d.failedLogins < :maxFailures")
    int claimLoginAttempt(@Param("id") UUID id, @Param("maxFailures") int maxFailures);

    /** Deletes the token once it has failed {@code maxFailures} times in a row: it is being guessed with. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("DELETE FROM DeviceToken d WHERE d.id = :id AND d.failedLogins >= :maxFailures")
    int revokeIfExhausted(@Param("id") UUID id, @Param("maxFailures") int maxFailures);

    /** A successful login from a known device: it gets a new token value, and its failures are forgotten. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE DeviceToken d SET d.tokenHash = :tokenHash, d.lastUsedAt = :now, d.failedLogins = 0 WHERE d.id = :id")
    int rotate(@Param("id") UUID id, @Param("tokenHash") String tokenHash, @Param("now") LocalDateTime now);

    /** Deletes all but the user's {@code keep} most recently used tokens, so the table can't grow per account. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(nativeQuery = true, value = """
            DELETE FROM device_tokens
            WHERE user_id = :userId
              AND id NOT IN (SELECT id FROM device_tokens WHERE user_id = :userId
                             ORDER BY last_used_at DESC, id LIMIT :keep)
            """)
    int keepNewest(@Param("userId") UUID userId, @Param("keep") int keep);

    @Modifying(clearAutomatically = true)
    @Query("DELETE FROM DeviceToken d WHERE d.lastUsedAt <= :cutoff")
    int deleteUnusedSince(@Param("cutoff") LocalDateTime cutoff);
}
