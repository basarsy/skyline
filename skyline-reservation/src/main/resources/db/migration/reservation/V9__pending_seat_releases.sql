-- Seat claims this service failed to give back to the schedule service (it was unreachable when a booking rolled
-- back or a cancellation committed). SeatReleaseRetrier retries each row until the release goes through, then
-- deletes it; releasing a claim again is safe.
CREATE TABLE pending_seat_releases (
    id               UUID PRIMARY KEY,
    flight_id        UUID NOT NULL,
    claim_ids        UUID[] NOT NULL,
    -- Failed releases so far, the first (immediate) one included.
    attempts         INT NOT NULL,
    next_attempt_at  TIMESTAMPTZ NOT NULL,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_error       TEXT
);

CREATE INDEX idx_pending_seat_releases_due ON pending_seat_releases (next_attempt_at);
