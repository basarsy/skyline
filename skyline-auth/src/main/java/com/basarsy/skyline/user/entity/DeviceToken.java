package com.basarsy.skyline.user.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.domain.Persistable;

/**
 * A browser that logged in to the account before. Logging in from it skips the account's login delay, so failures
 * from elsewhere can't hold the owner off. Only the token's hash is stored: the table alone lets nobody skip
 * anything. The token changes on every login from the device ({@code createdAt} stays: when the device became
 * known).
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "device_tokens")
public class DeviceToken implements Persistable<UUID> {

    /** A token not used to log in for this long is no longer accepted, and its row is deleted. */
    public static final Duration UNUSED_LIFETIME = Duration.ofDays(90);

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "token_hash", nullable = false, unique = true, length = 64)
    private String tokenHash;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "last_used_at", nullable = false)
    private LocalDateTime lastUsedAt;

    /** Wrong passwords in a row with this token. */
    @Column(name = "failed_logins", nullable = false)
    private int failedLogins;

    /** The id is assigned, so without this save() would SELECT before every INSERT. */
    @Transient
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private boolean persisted;

    public DeviceToken(UUID id, UUID userId, String tokenHash, LocalDateTime createdAt) {
        this.id = id;
        this.userId = userId;
        this.tokenHash = tokenHash;
        this.createdAt = createdAt;
        this.lastUsedAt = createdAt;
    }

    /** Whether the token may still be used at {@code now}. */
    public boolean isUsableAt(LocalDateTime now) {
        return lastUsedAt.plus(UNUSED_LIFETIME).isAfter(now);
    }

    /** SHA-256, hex: a token is 256 random bits, so a fast unsalted hash is enough to keep it out of the table. */
    public static String hash(String token) {
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }

    @Override
    public boolean isNew() {
        return !persisted;
    }

    @PostLoad
    @PostPersist
    void markPersisted() {
        persisted = true;
    }
}
