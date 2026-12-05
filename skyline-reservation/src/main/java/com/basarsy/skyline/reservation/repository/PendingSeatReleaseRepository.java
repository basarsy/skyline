package com.basarsy.skyline.reservation.repository;

import java.sql.PreparedStatement;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Plain JDBC access to {@code pending_seat_releases}, in the caller's transaction. Times recorded after a call to
 * the schedule service use {@code clock_timestamp()} (the actual time): the retrier's transaction spans those
 * calls, so {@code now()} there would be the claim time.
 */
@Repository
@RequiredArgsConstructor
public class PendingSeatReleaseRepository {

    /** Claims a flight's schedule service may still hold for this service, and how often giving them back failed. */
    public record PendingSeatRelease(UUID id, UUID flightId, List<UUID> claimIds, int attempts) {}

    private final JdbcTemplate jdbc;

    /** A release that has failed once, due again {@code backoff} from now. */
    public void insert(UUID flightId, List<UUID> claimIds, String error, Duration backoff) {
        jdbc.update(con -> {
            PreparedStatement statement = con.prepareStatement("""
                    INSERT INTO pending_seat_releases (id, flight_id, claim_ids, attempts, next_attempt_at, last_error)
                    VALUES (?, ?, ?, 1, clock_timestamp() + ? * INTERVAL '1 millisecond', ?)""");
            statement.setObject(1, UUID.randomUUID());
            statement.setObject(2, flightId);
            statement.setArray(3, con.createArrayOf("uuid", claimIds.toArray()));
            statement.setLong(4, backoff.toMillis());
            statement.setString(5, error);
            return statement;
        });
    }

    /**
     * Locks up to {@code limit} due releases, the longest due first, until the transaction ends. SKIP LOCKED
     * leaves releases another instance is retrying to that instance instead of waiting for them, so no release is
     * retried by two instances at once.
     */
    public List<PendingSeatRelease> claimDue(int limit) {
        return jdbc.query("""
                SELECT id, flight_id, claim_ids, attempts FROM pending_seat_releases
                WHERE next_attempt_at <= now()
                ORDER BY next_attempt_at
                LIMIT ?
                FOR UPDATE SKIP LOCKED""",
                (rs, row) -> new PendingSeatRelease(rs.getObject("id", UUID.class),
                        rs.getObject("flight_id", UUID.class),
                        Arrays.asList((UUID[]) rs.getArray("claim_ids").getArray()), rs.getInt("attempts")),
                limit);
    }

    public void delete(UUID id) {
        jdbc.update("DELETE FROM pending_seat_releases WHERE id = ?", id);
    }

    /** Records another failure; the release is due again {@code backoff} after now (the failure). */
    public void markFailed(UUID id, int attempts, String error, Duration backoff) {
        jdbc.update("""
                UPDATE pending_seat_releases
                SET attempts = ?, last_error = ?, next_attempt_at = clock_timestamp() + ? * INTERVAL '1 millisecond'
                WHERE id = ?""",
                attempts, error, backoff.toMillis(), id);
    }
}
