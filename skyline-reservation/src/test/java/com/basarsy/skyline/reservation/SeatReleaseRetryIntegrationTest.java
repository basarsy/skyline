package com.basarsy.skyline.reservation;

import static com.basarsy.skyline.reservation.SeatTestFixtures.actAs;
import static com.basarsy.skyline.reservation.SeatTestFixtures.passenger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.basarsy.skyline.common.exception.SkylineException;
import com.basarsy.skyline.reservation.client.FleetClient;
import com.basarsy.skyline.reservation.client.ScheduleClient;
import com.basarsy.skyline.reservation.client.dto.FlightResponse;
import com.basarsy.skyline.reservation.client.dto.FlightStatus;
import com.basarsy.skyline.reservation.dto.ReservationRequest;
import com.basarsy.skyline.reservation.dto.ReservationResponse;
import com.basarsy.skyline.reservation.entity.CabinClass;
import com.basarsy.skyline.reservation.repository.ReservationRepository;
import com.basarsy.skyline.reservation.service.ReservationService;
import com.basarsy.skyline.reservation.service.SeatReleaseRetrier;
import java.sql.Array;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/**
 * The schedule service is unreachable when a seat should be given back: the release is queued, and a later run
 * of the retrier gives the seat back once the schedule service answers again.
 */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class SeatReleaseRetryIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"));

    @Container
    @ServiceConnection(name = "redis")
    static GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);

    @MockitoBean
    ScheduleClient scheduleClient;

    @MockitoBean
    FleetClient fleetClient;

    @Autowired
    ReservationService reservations;

    @Autowired
    ReservationRepository reservationRepository;

    @Autowired
    SeatReleaseRetrier retrier;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate transactions;

    private final UUID flightId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM pending_seat_releases");
        when(scheduleClient.getFlight(flightId)).thenReturn(SeatTestFixtures.flight(flightId));
        when(fleetClient.getSeatLayout(any())).thenReturn(SeatTestFixtures.layout());
        actAs(UUID.randomUUID());
    }

    @AfterEach
    void clearUser() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aSeatThatCouldNotBeGivenBackAfterACancellationIsReleasedOnceTheScheduleServiceIsBack() {
        ReservationResponse booked = reservations.bookFlight(
                new ReservationRequest(flightId, passenger("Ada"), CabinClass.ECONOMY));
        UUID claim = reservationRepository.findById(booked.getId()).orElseThrow().getSeatClaimId();
        doThrow(new RuntimeException("Connection refused")).when(scheduleClient).releaseSeat(any(), any());

        reservations.cancelReservation(booked.getId());

        List<Pending> queued = pending();
        assertThat(queued).hasSize(1);
        assertThat(queued.get(0).flightId()).isEqualTo(flightId);
        assertThat(queued.get(0).claimIds()).containsExactly(claim);
        assertThat(queued.get(0).lastError()).contains("Connection refused");

        makeDue();
        assertThat(retrier.retryDue()).isEqualTo(1);

        verify(scheduleClient).releaseSeats(flightId, new ScheduleClient.SeatClaims(List.of(claim)));
        assertThat(pending()).isEmpty();
    }

    @Test
    void seatsABookingThatRolledBackCouldNotGiveBackAreReleasedOnceTheScheduleServiceIsBack() {
        // The flight is cancelled while it is being booked: the booking is refused after its seat was claimed.
        FlightResponse cancelled = SeatTestFixtures.flight(flightId);
        cancelled.setStatus(FlightStatus.CANCELLED);
        when(scheduleClient.getFlight(flightId)).thenReturn(SeatTestFixtures.flight(flightId), cancelled);
        doThrow(new RuntimeException("Connection refused")).when(scheduleClient).releaseSeats(any(), any());
        var claim = org.mockito.ArgumentCaptor.forClass(ScheduleClient.SeatClaims.class);

        assertThatThrownBy(() -> reservations.bookFlight(
                new ReservationRequest(flightId, passenger("Bo"), CabinClass.ECONOMY)))
                .hasMessage("This flight was cancelled while it was being booked");

        verify(scheduleClient).claimSeats(eq(flightId), claim.capture());
        List<Pending> queued = pending();
        assertThat(queued).hasSize(1);
        assertThat(queued.get(0).claimIds()).isEqualTo(claim.getValue().claimIds());

        doNothing().when(scheduleClient).releaseSeats(any(), any());
        clearInvocations(scheduleClient);
        makeDue();
        assertThat(retrier.retryDue()).isEqualTo(1);

        verify(scheduleClient).releaseSeats(flightId, claim.getValue());
        assertThat(pending()).isEmpty();
    }

    @Test
    void aReleaseThatKeepsFailingBacksOffLongerEachTime() {
        UUID claim = UUID.randomUUID();
        retrier.enqueue(flightId, List.of(claim), new RuntimeException("Connection refused"));
        Pending first = pending().get(0);
        assertThat(first.attempts()).isEqualTo(1);
        Duration firstWait = Duration.between(first.createdAt(), first.nextAttemptAt());
        assertThat(firstWait).isPositive();

        doThrow(new RuntimeException("Read timed out")).when(scheduleClient).releaseSeats(any(), any());
        makeDue();
        assertThat(retrier.retryDue()).isZero();

        Pending second = pending().get(0);
        assertThat(second.attempts()).isEqualTo(2);
        assertThat(second.lastError()).contains("Read timed out");
        assertThat(untilDue()).isGreaterThan(firstWait);

        // Not due yet: the next run leaves it alone.
        clearInvocations(scheduleClient);
        assertThat(retrier.retryDue()).isZero();
        verify(scheduleClient, never()).releaseSeats(any(), any());
    }

    @Test
    void aReleaseTheScheduleServiceAnswersWithNothingToReleaseIsDone() {
        retrier.enqueue(flightId, List.of(UUID.randomUUID()), new RuntimeException("Connection refused"));
        doThrow(new SkylineException("Flight not found", HttpStatus.NOT_FOUND))
                .when(scheduleClient).releaseSeats(any(), any());
        makeDue();

        retrier.retryDue();

        assertThat(pending()).isEmpty();
    }

    @Test
    void aReleaseTheScheduleServiceRefusesAsABadRequestStaysQueued() {
        // A 400 means this service sent a request the endpoint refuses (a bug), not that the seat is already free:
        // dropping it would leak the seat, so it keeps failing visibly until someone looks.
        retrier.enqueue(flightId, List.of(UUID.randomUUID()), new RuntimeException("Connection refused"));
        doThrow(new SkylineException("Validation failed", HttpStatus.BAD_REQUEST))
                .when(scheduleClient).releaseSeats(any(), any());
        makeDue();

        assertThat(retrier.retryDue()).isZero();

        Pending queued = pending().get(0);
        assertThat(queued.attempts()).isEqualTo(2);
        assertThat(queued.lastError()).contains("Validation failed");
    }

    @Test
    void aReleaseAnotherInstanceIsRetryingIsSkipped() throws Exception {
        retrier.enqueue(flightId, List.of(UUID.randomUUID()), new RuntimeException("Connection refused"));
        makeDue();
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(1);
        // Another instance's run holds the row, as its claim does while it calls the schedule service.
        CompletableFuture<Void> otherInstance = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(
                status -> {
                    jdbc.queryForList("SELECT id FROM pending_seat_releases FOR UPDATE");
                    locked.countDown();
                    try {
                        done.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }));
        assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();

        try {
            assertThat(retrier.retryDue()).isZero();
            verify(scheduleClient, never()).releaseSeats(any(), any());
        } finally {
            done.countDown();
            otherInstance.get(10, TimeUnit.SECONDS);
        }
        assertThat(pending()).hasSize(1);
    }

    private void makeDue() {
        jdbc.update("UPDATE pending_seat_releases SET next_attempt_at = now() - INTERVAL '1 second'");
    }

    private Duration untilDue() {
        Double seconds = jdbc.queryForObject(
                "SELECT EXTRACT(EPOCH FROM next_attempt_at - clock_timestamp()) FROM pending_seat_releases",
                Double.class);
        return Duration.ofMillis(Math.round(seconds * 1000));
    }

    private List<Pending> pending() {
        return jdbc.query("""
                SELECT flight_id, claim_ids, attempts, created_at, next_attempt_at, last_error
                FROM pending_seat_releases ORDER BY created_at""",
                (rs, row) -> {
                    Array claims = rs.getArray("claim_ids");
                    return new Pending(rs.getObject("flight_id", UUID.class),
                            Arrays.asList((UUID[]) claims.getArray()), rs.getInt("attempts"),
                            rs.getObject("created_at", OffsetDateTime.class),
                            rs.getObject("next_attempt_at", OffsetDateTime.class), rs.getString("last_error"));
                });
    }

    private record Pending(UUID flightId, List<UUID> claimIds, int attempts, OffsetDateTime createdAt,
            OffsetDateTime nextAttemptAt, String lastError) {}
}
