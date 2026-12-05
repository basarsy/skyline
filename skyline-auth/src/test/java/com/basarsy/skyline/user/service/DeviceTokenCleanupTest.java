package com.basarsy.skyline.user.service;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.basarsy.skyline.user.repository.DeviceTokenRepository;
import java.time.Instant;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

class DeviceTokenCleanupTest {

    @Test
    void deletesTheTokensNoLongerAcceptedAfter90DaysUnused() {
        var repository = mock(DeviceTokenRepository.class);
        var clock = new MutableClock(Instant.parse("2030-06-01T09:00:00Z"));

        new DeviceTokenCleanup(repository, clock).deleteExpired();

        verify(repository).deleteUnusedSince(LocalDateTime.of(2030, 3, 3, 9, 0));
    }
}
