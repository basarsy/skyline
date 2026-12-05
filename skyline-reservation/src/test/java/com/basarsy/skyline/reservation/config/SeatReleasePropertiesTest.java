package com.basarsy.skyline.reservation.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class SeatReleasePropertiesTest {

    private final SeatReleaseProperties properties =
            new SeatReleaseProperties(50, Duration.ofSeconds(30), Duration.ofMinutes(10), 5);

    @Test
    void theBackoffStartsAtTheRetryBackoffAndDoublesOnEachFailure() {
        assertThat(properties.backoffAfter(1)).isEqualTo(Duration.ofSeconds(30));
        assertThat(properties.backoffAfter(2)).isEqualTo(Duration.ofSeconds(60));
        assertThat(properties.backoffAfter(3)).isEqualTo(Duration.ofSeconds(120));
        assertThat(properties.backoffAfter(5)).isEqualTo(Duration.ofSeconds(480));
    }

    @Test
    void theBackoffNeverExceedsTheMaximum() {
        assertThat(properties.backoffAfter(6)).isEqualTo(Duration.ofMinutes(10));
        assertThat(properties.backoffAfter(100)).isEqualTo(Duration.ofMinutes(10));
        assertThat(properties.backoffAfter(Integer.MAX_VALUE)).isEqualTo(Duration.ofMinutes(10));
    }
}
