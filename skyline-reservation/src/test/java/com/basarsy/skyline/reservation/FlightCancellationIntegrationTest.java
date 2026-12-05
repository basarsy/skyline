package com.basarsy.skyline.reservation;

import static com.basarsy.skyline.reservation.SeatTestFixtures.actAs;
import static com.basarsy.skyline.reservation.SeatTestFixtures.passenger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.basarsy.skyline.reservation.client.FleetClient;
import com.basarsy.skyline.reservation.client.ScheduleClient;
import com.basarsy.skyline.reservation.client.dto.FlightCancelledEvent;
import com.basarsy.skyline.reservation.client.dto.FlightResponse;
import com.basarsy.skyline.reservation.client.dto.FlightStatus;
import com.basarsy.skyline.reservation.dto.AncillaryLineResponse;
import com.basarsy.skyline.reservation.dto.GroupReservationRequest;
import com.basarsy.skyline.reservation.dto.ReservationResponse;
import com.basarsy.skyline.reservation.entity.CabinClass;
import com.basarsy.skyline.reservation.entity.FareType;
import com.basarsy.skyline.reservation.entity.Reservation;
import com.basarsy.skyline.reservation.entity.ReservationAncillary;
import com.basarsy.skyline.reservation.entity.ReservationStatus;
import com.basarsy.skyline.reservation.listener.FlightCancellationListener;
import com.basarsy.skyline.reservation.repository.ReservationRepository;
import com.basarsy.skyline.reservation.service.ReservationService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/** The airline cancels a flight: its bookings end, every add-on is paid back, and no seat is released here. */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class FlightCancellationIntegrationTest {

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
    FlightCancellationListener listener;

    @Autowired
    ReservationRepository reservationRepository;

    private final UUID cancelledFlight = UUID.randomUUID();
    private final UUID otherFlight = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        when(scheduleClient.getFlight(cancelledFlight)).thenReturn(SeatTestFixtures.flight(cancelledFlight));
        when(scheduleClient.getFlight(otherFlight)).thenReturn(SeatTestFixtures.flight(otherFlight));
        when(fleetClient.getSeatLayout(any())).thenReturn(SeatTestFixtures.layout());
        actAs(UUID.randomUUID());
    }

    @AfterEach
    void clearUser() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aFlightsCancellationRefundsEveryAddOnAndBringsTotalsBackToTheFare() {
        ReservationResponse ada = bookWithBagAndMeal(cancelledFlight, "Ada");
        ReservationResponse bo = bookWithBagAndMeal(otherFlight, "Bo");

        listener.handleFlightCancelled(new FlightCancelledEvent(cancelledFlight));

        // A BASIC fare's bag is refunded too: the airline cancelled, not the passenger.
        ReservationResponse cancelled = reservations.getReservation(ada.getId());
        assertThat(cancelled.getStatus()).isEqualTo(ReservationStatus.CANCELLED);
        assertThat(cancelled.getAncillaries()).extracting(AncillaryLineResponse::status)
                .containsOnly(ReservationAncillary.Status.REFUNDED);
        assertThat(cancelled.getTotalPrice()).isEqualByComparingTo(cancelled.getFarePrice());

        ReservationResponse untouched = reservations.getReservation(bo.getId());
        assertThat(untouched.getStatus()).isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(untouched.getAncillaries()).extracting(AncillaryLineResponse::status)
                .containsOnly(ReservationAncillary.Status.ACTIVE);
        assertThat(untouched.getTotalPrice()).isEqualByComparingTo(bo.getTotalPrice());
    }

    @Test
    void aRedeliveredCancellationChangesNothing() {
        ReservationResponse ada = bookWithBagAndMeal(cancelledFlight, "Ada");
        listener.handleFlightCancelled(new FlightCancelledEvent(cancelledFlight));
        Reservation once = reservationRepository.findById(ada.getId()).orElseThrow();
        ReservationResponse afterOnce = reservations.getReservation(ada.getId());

        listener.handleFlightCancelled(new FlightCancelledEvent(cancelledFlight));

        Reservation twice = reservationRepository.findById(ada.getId()).orElseThrow();
        assertThat(twice.getVersion()).isEqualTo(once.getVersion());
        assertThat(twice.getUpdatedAt()).isEqualTo(once.getUpdatedAt());
        ReservationResponse afterTwice = reservations.getReservation(ada.getId());
        assertThat(afterTwice.getStatus()).isEqualTo(ReservationStatus.CANCELLED);
        assertThat(afterTwice.getTotalPrice()).isEqualByComparingTo(afterOnce.getTotalPrice());
        assertThat(afterTwice.getAncillaries()).isEqualTo(afterOnce.getAncillaries());
    }

    @Test
    void aBookingLeftConfirmedOnACancelledFlightCanBeCancelledAndIsRefundedLikeTheRest() {
        // Committed after the flight's cancellation event was handled, so it was never cancelled with the rest.
        ReservationResponse ada = bookWithBagAndMeal(cancelledFlight, "Ada");
        FlightResponse cancelled = SeatTestFixtures.flight(cancelledFlight);
        cancelled.setStatus(FlightStatus.CANCELLED);
        when(scheduleClient.getFlight(cancelledFlight)).thenReturn(cancelled);

        reservations.cancelReservation(ada.getId());

        ReservationResponse after = reservations.getReservation(ada.getId());
        assertThat(after.getStatus()).isEqualTo(ReservationStatus.CANCELLED);
        assertThat(after.getAncillaries()).extracting(AncillaryLineResponse::status)
                .containsOnly(ReservationAncillary.Status.REFUNDED);
        assertThat(after.getTotalPrice()).isEqualByComparingTo(after.getFarePrice());
        // The schedule service released every claim on the flight when it cancelled it.
        verify(scheduleClient, never()).releaseSeat(any(), any());
        verify(scheduleClient, never()).releaseSeats(any(), any());
        verify(scheduleClient, never()).incrementSeat(any());
    }

    private ReservationResponse bookWithBagAndMeal(UUID flightId, String name) {
        ReservationResponse booked = reservations.bookGroup(new GroupReservationRequest(List.of(passenger(name)),
                List.of(new GroupReservationRequest.Leg(flightId, CabinClass.ECONOMY, FareType.BASIC)), List.of(),
                List.of(new GroupReservationRequest.Extra(0, flightId, "CHECKED_BAG_20", 1),
                        new GroupReservationRequest.Extra(0, flightId, "MEAL_HOT", 1)))).reservations().get(0);
        assertThat(booked.getTotalPrice()).isGreaterThan(booked.getFarePrice());
        assertThat(booked.getAncillaries()).hasSize(2);
        return booked;
    }
}
