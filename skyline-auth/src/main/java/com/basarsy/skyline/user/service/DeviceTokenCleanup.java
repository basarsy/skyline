package com.basarsy.skyline.user.service;

import com.basarsy.skyline.user.entity.DeviceToken;
import com.basarsy.skyline.user.repository.DeviceTokenRepository;
import java.time.Clock;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Device tokens unused for too long are no longer accepted, so their rows are only dead weight. */
@Slf4j
@Component
@RequiredArgsConstructor
public class DeviceTokenCleanup {

    private final DeviceTokenRepository deviceTokenRepository;
    private final Clock clock;

    @Scheduled(cron = "${skyline.auth.device-token.cleanup-cron:0 47 * * * *}")
    @Transactional
    public void deleteExpired() {
        var cutoff = LocalDateTime.now(clock).minus(DeviceToken.UNUSED_LIFETIME);
        int deleted = deviceTokenRepository.deleteUnusedSince(cutoff);
        if (deleted > 0) {
            log.info("Deleted {} expired device tokens", deleted);
        }
    }
}
