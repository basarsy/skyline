package com.basarsy.skyline.reservation.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings of the retries of seat releases that failed ({@code skyline.seat-releases.*}, see
 * {@code SeatReleaseRetrier}). The interval between runs is {@code skyline.seat-releases.retry-interval}.
 *
 * @param batchSize          queued releases claimed per run
 * @param retryBackoff       delay before the first retry of a failed release, doubled on each further failure
 * @param maxRetryBackoff    upper bound of that delay
 * @param errorAfterAttempts failures after which each further failure is logged at ERROR instead of WARN
 */
@ConfigurationProperties("skyline.seat-releases")
public record SeatReleaseProperties(
        int batchSize,
        Duration retryBackoff,
        Duration maxRetryBackoff,
        int errorAfterAttempts) {

    /** Delay before the next attempt of a release that has now failed {@code attempts} (at least 1) times. */
    public Duration backoffAfter(int attempts) {
        Duration delay = retryBackoff.multipliedBy(1L << Math.min(attempts - 1, 30));
        return delay.compareTo(maxRetryBackoff) > 0 ? maxRetryBackoff : delay;
    }
}
