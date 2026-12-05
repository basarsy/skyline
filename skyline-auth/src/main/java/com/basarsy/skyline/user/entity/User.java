package com.basarsy.skyline.user.entity;

import com.basarsy.skyline.common.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "users")
public class User extends BaseEntity {

    @Column(nullable = false, unique = true)
    private String email;

    @Column(name = "password_hash", nullable = false)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private UserRole role;

    @Column(name = "is_enabled", nullable = false)
    private boolean enabled = true;

    /** Wrong passwords in a row (from unknown devices) since the last successful login. */
    @Column(name = "failed_logins", nullable = false)
    private int failedLogins;

    /**
     * No login attempt from an unknown device is checked before this (UTC), after more than a few wrong passwords
     * in a row; null when not held off. See {@code UserRepository.claimLoginAttempt}.
     */
    @Column(name = "locked_until")
    private LocalDateTime lockedUntil;
}
