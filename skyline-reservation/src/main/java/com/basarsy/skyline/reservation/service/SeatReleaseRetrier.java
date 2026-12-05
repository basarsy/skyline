package com.basarsy.skyline.reservation.service;

import com.basarsy.skyline.common.exception.SkylineException;
import com.basarsy.skyline.reservation.client.ScheduleClient;
import com.basarsy.skyline.reservation.config.SeatReleaseProperties;
import com.basarsy.skyline.reservation.repository.PendingSeatReleaseRepository;
import com.basarsy.skyline.reservation.repository.PendingSeatReleaseRepository.PendingSeatRelease;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.event.Level;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Gives back seat claims whose release failed (the schedule service was unreachable), so a short outage doesn't
 * leave those seats held for good and the flight looking sold out.
 *
 * <p>A failed release is queued in a transaction of its own: it fails after the booking's transaction has ended
 * (rolled back, or the cancellation committed). Each run claims a batch of due releases with
 * {@code FOR UPDATE SKIP LOCKED}, so several instances can run at once without retrying the same one, and calls
 * the schedule service again; releasing a claim twice gives back nothing more. A release that goes through is
 * deleted. The first failure is recorded on its row (attempts, last error, and an exponential backoff before it is
 * due again) and ends the run, since the schedule service is most likely unreachable for the rest of the batch
 * too. Releases are never given up on.
 */
@Slf4j
@Service
public class SeatReleaseRetrier {

    /**
     * Definite answers that retrying won't change: the flight is gone, or the claims hold nothing to give back. A 400
     * is not one of them: it means this service sent a request the endpoint refuses (a bug), and treating it as done
     * would leak the seat silently, so it stays queued and ends up logged with the SEAT_RELEASE_FAILING marker.
     */
    private static final Set<HttpStatus> NOTHING_TO_RELEASE =
            Set.of(HttpStatus.NOT_FOUND, HttpStatus.CONFLICT, HttpStatus.GONE);

    private final PendingSeatReleaseRepository pending;
    private final ScheduleClient scheduleClient;
    private final SeatReleaseProperties properties;
    private final TransactionTemplate newTransaction;

    public SeatReleaseRetrier(PendingSeatReleaseRepository pending, ScheduleClient scheduleClient,
            SeatReleaseProperties properties, PlatformTransactionManager transactionManager) {
        this.pending = pending;
        this.scheduleClient = scheduleClient;
        this.properties = properties;
        // Also when called from a transaction's completion callback, whose transaction is over.
        this.newTransaction = new TransactionTemplate(transactionManager);
        this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Whether a failed release was a definite answer that there is nothing (more) to give back. */
    static boolean nothingToRelease(Exception failure) {
        return failure instanceof SkylineException answer && NOTHING_TO_RELEASE.contains(answer.getStatus());
    }

    /** Queues a release that has just failed once, to be retried after the first backoff. */
    public void enqueue(UUID flightId, List<UUID> claimIds, Exception failure) {
        newTransaction.executeWithoutResult(status ->
                pending.insert(flightId, claimIds, failure.toString(), properties.backoffAfter(1)));
    }

    @Scheduled(fixedDelayString = "${skyline.seat-releases.retry-interval}",
            initialDelayString = "${skyline.seat-releases.retry-interval}")
    void run() {
        retryDue();
    }

    /** Retries one batch of due releases and returns how many are done. */
    public int retryDue() {
        Integer done = newTransaction.execute(status -> {
            int count = 0;
            for (PendingSeatRelease release : pending.claimDue(properties.batchSize())) {
                try {
                    scheduleClient.releaseSeats(release.flightId(), new ScheduleClient.SeatClaims(release.claimIds()));
                } catch (RuntimeException e) {
                    if (!nothingToRelease(e)) {
                        recordFailure(release, e);
                        break;
                    }
                    log.warn("Seat release for flight {} claims {} answered {}: nothing to give back", release.flightId(),
                            release.claimIds(), e.getMessage());
                }
                pending.delete(release.id());
                count++;
            }
            return count;
        });
        if (done != null && done > 0) {
            log.info("Retried {} seat release(s) that had failed", done);
        }
        return done == null ? 0 : done;
    }

    private void recordFailure(PendingSeatRelease release, Exception cause) {
        int attempts = release.attempts() + 1;
        Duration backoff = properties.backoffAfter(attempts);
        pending.markFailed(release.id(), attempts, cause.toString(), backoff);
        // ERROR (with a stable marker for alerting) once a release keeps failing; it is still retried.
        boolean stuck = attempts >= properties.errorAfterAttempts();
        log.atLevel(stuck ? Level.ERROR : Level.WARN).log(
                "{}Seat release for flight {} claims {} failed (attempt {}), retrying in {}: {}",
                stuck ? "SEAT_RELEASE_FAILING " : "", release.flightId(), release.claimIds(), attempts, backoff,
                cause.toString());
    }
}
