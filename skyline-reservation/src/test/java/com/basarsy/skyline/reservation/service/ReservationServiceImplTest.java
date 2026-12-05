package com.basarsy.skyline.reservation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.basarsy.skyline.common.pricing.PricingProperties;
import com.basarsy.skyline.common.security.SkylineUserDetails;
import com.basarsy.skyline.reservation.client.FleetClient;
import com.basarsy.skyline.reservation.client.ScheduleClient;
import com.basarsy.skyline.reservation.client.dto.FlightResponse;
import com.basarsy.skyline.reservation.client.dto.FlightStatus;
import com.basarsy.skyline.reservation.dto.PassengerRequest;
import com.basarsy.skyline.reservation.dto.ReservationRequest;
import com.basarsy.skyline.reservation.entity.CabinClass;
import com.basarsy.skyline.reservation.entity.Passenger;
import com.basarsy.skyline.reservation.entity.Reservation;
import com.basarsy.skyline.reservation.entity.ReservationStatus;
import com.basarsy.skyline.reservation.listener.FlightCancellationListener;
import com.basarsy.skyline.reservation.mapper.PassengerMapper;
import com.basarsy.skyline.reservation.mapper.ReservationMapper;
import com.basarsy.skyline.reservation.repository.PassengerRepository;
import com.basarsy.skyline.reservation.repository.ReservationRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Drives the transaction-synchronization callbacks by hand (as Spring's transaction manager would) to
 * prove seats are returned exactly when the reservation transaction does not commit.
 */
class ReservationServiceImplTest {

    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID FLIGHT_ID = UUID.randomUUID();
    private static final LocalDateTime NOW = LocalDateTime.of(2030, 6, 1, 9, 0);
    private static final Clock CLOCK = Clock.fixed(NOW.toInstant(ZoneOffset.UTC), ZoneOffset.UTC);

    private final ReservationRepository reservationRepository = mock(ReservationRepository.class);
    private final PassengerRepository passengerRepository = mock(PassengerRepository.class);
    private final ScheduleClient scheduleClient = mock(ScheduleClient.class);
    private final ReservationMapper reservationMapper = mock(ReservationMapper.class);
    private final PassengerMapper passengerMapper = mock(PassengerMapper.class);

    private final com.basarsy.skyline.reservation.event.BookingEvents bookingEvents =
            mock(com.basarsy.skyline.reservation.event.BookingEvents.class);
    private final FlightCancellationListener flightCancellations = mock(FlightCancellationListener.class);
    private final ReservationServiceImpl service =new ReservationServiceImpl(
            reservationRepository, passengerRepository, scheduleClient, reservationMapper, passengerMapper, new PricingProperties("EUR"), mock(CabinInventory.class),
            mock(SeatLayoutProvider.class), mock(SeatPricing.class), mock(SeatSelectionService.class),
            mock(com.basarsy.skyline.reservation.repository.ReservationAncillaryRepository.class),
            mock(AncillaryService.class), bookingEvents, flightCancellations, mock(SeatReleaseRetrier.class), CLOCK);

    @BeforeEach
    void setUp() {
        TransactionSynchronizationManager.initSynchronization();
        var principal = new SkylineUserDetails(USER_ID, "pax@test.local", null,
                List.of(new SimpleGrantedAuthority("ROLE_PASSENGER")));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));

        FlightResponse flight = FlightResponse.builder()
                .id(FLIGHT_ID).status(FlightStatus.SCHEDULED).availableSeats(100).basePrice(BigDecimal.TEN)
                .departureTime(NOW.plusDays(2)).build();
        when(scheduleClient.getFlight(FLIGHT_ID)).thenReturn(flight);
        when(passengerMapper.toEntity(any())).thenAnswer(inv -> new Passenger());
        when(passengerRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(reservationRepository.existsByPnr(anyString())).thenReturn(false);
    }

    @AfterEach
    void tearDown() {
        TransactionSynchronizationManager.clearSynchronization();
        SecurityContextHolder.clearContext();
    }

    @Test
    void bookingThatFailsToPersistReleasesTheClaimedSeat() {
        when(reservationRepository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("dup"));

        assertThatThrownBy(() -> service.bookFlight(request())).isInstanceOf(DataIntegrityViolationException.class);
        var claim = org.mockito.ArgumentCaptor.forClass(ScheduleClient.SeatClaims.class);
        verify(scheduleClient).claimSeats(org.mockito.ArgumentMatchers.eq(FLIGHT_ID), claim.capture());
        verify(scheduleClient, never()).releaseSeats(any(), any());

        completeTransaction(TransactionSynchronization.STATUS_ROLLED_BACK);

        verify(scheduleClient).releaseSeats(FLIGHT_ID, claim.getValue());
    }

    @Test
    void aClaimWhoseResponseWasLostIsStillReleasedOnRollback() {
        // The schedule service may have taken the seat before the connection dropped.
        org.mockito.Mockito.doThrow(new RuntimeException("Read timed out"))
                .when(scheduleClient).claimSeats(any(), any());

        assertThatThrownBy(() -> service.bookFlight(request())).hasMessage("Read timed out");
        var claim = org.mockito.ArgumentCaptor.forClass(ScheduleClient.SeatClaims.class);
        verify(scheduleClient).claimSeats(org.mockito.ArgumentMatchers.eq(FLIGHT_ID), claim.capture());

        completeTransaction(TransactionSynchronization.STATUS_ROLLED_BACK);

        verify(scheduleClient).releaseSeats(FLIGHT_ID, claim.getValue());
    }

    @Test
    void aClaimTheScheduleRefusedIsNotReleased() {
        org.mockito.Mockito.doThrow(new com.basarsy.skyline.common.exception.SkylineException(
                "Flight is fully booked", org.springframework.http.HttpStatus.CONFLICT))
                .when(scheduleClient).claimSeats(any(), any());

        assertThatThrownBy(() -> service.bookFlight(request())).hasMessage("Flight is fully booked");
        completeTransaction(TransactionSynchronization.STATUS_ROLLED_BACK);

        verify(scheduleClient, never()).releaseSeats(any(), any());
    }

    @Test
    void anUnknownCommitOutcomeKeepsTheSeat() {
        when(reservationRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(reservationMapper.toResponse(any())).thenReturn(new com.basarsy.skyline.reservation.dto.ReservationResponse());

        service.bookFlight(request());
        completeTransaction(TransactionSynchronization.STATUS_UNKNOWN);

        verify(scheduleClient, never()).releaseSeats(any(), any());
        verify(scheduleClient, never()).incrementSeat(any());
    }

    @Test
    void aFlightWhoseSalesHaveClosedIsRefusedBeforeAnySeatIsTaken() {
        when(scheduleClient.getFlight(FLIGHT_ID)).thenReturn(FlightResponse.builder().id(FLIGHT_ID)
                .status(FlightStatus.SCHEDULED).availableSeats(100).basePrice(BigDecimal.TEN)
                .departureTime(NOW.plusMinutes(59)).build());

        assertThatThrownBy(() -> service.bookFlight(request()))
                .hasMessage("Sales for this flight have closed");
        verify(scheduleClient, never()).claimSeats(any(), any());
    }

    @Test
    void bookingThatCommitsKeepsTheSeatAndRecordsItsClaim() {
        when(reservationRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(reservationMapper.toResponse(any())).thenReturn(new com.basarsy.skyline.reservation.dto.ReservationResponse());
        var saved = org.mockito.ArgumentCaptor.forClass(Reservation.class);

        service.bookFlight(request());
        completeTransaction(TransactionSynchronization.STATUS_COMMITTED);

        var claim = org.mockito.ArgumentCaptor.forClass(ScheduleClient.SeatClaims.class);
        verify(scheduleClient).claimSeats(org.mockito.ArgumentMatchers.eq(FLIGHT_ID), claim.capture());
        verify(scheduleClient, never()).releaseSeats(any(), any());
        verify(reservationRepository).saveAndFlush(saved.capture());
        assertThat(claim.getValue().claimIds()).containsExactly(saved.getValue().getSeatClaimId());
    }

    @Test
    void bookingResponseCarriesTheConfiguredCurrency() {
        when(reservationRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(reservationMapper.toResponse(any())).thenReturn(new com.basarsy.skyline.reservation.dto.ReservationResponse());

        assertThat(service.bookFlight(request()).getCurrency()).isEqualTo("EUR");
    }

    @Test
    void bookingGetsAnUnambiguousSixCharacterPnr() {
        when(reservationRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(reservationMapper.toResponse(any())).thenReturn(new com.basarsy.skyline.reservation.dto.ReservationResponse());
        var saved = org.mockito.ArgumentCaptor.forClass(Reservation.class);

        service.bookFlight(request());

        verify(reservationRepository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getPnr()).matches("[A-HJ-NP-Z2-9]{6}");
    }

    @Test
    void theContactEmailDefaultsToTheAccountsAndTheBookingIsAnnounced() {
        when(reservationRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(reservationMapper.toResponse(any())).thenReturn(new com.basarsy.skyline.reservation.dto.ReservationResponse());
        var saved = org.mockito.ArgumentCaptor.forClass(Reservation.class);

        service.bookFlight(request());

        verify(reservationRepository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getContactEmail()).isEqualTo("pax@test.local");
        verify(bookingEvents).booked(org.mockito.ArgumentMatchers.eq(saved.getValue().getId()),
                org.mockito.ArgumentMatchers.argThat(list -> list.size() == 1
                        && list.get(0).reservation() == saved.getValue()
                        && list.get(0).flight().getId().equals(FLIGHT_ID)));
    }

    @Test
    void aContactEmailGivenByAPassengerIsIgnoredForTheirAccountsEmail() {
        when(reservationRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(reservationMapper.toResponse(any())).thenReturn(new com.basarsy.skyline.reservation.dto.ReservationResponse());
        var saved = org.mockito.ArgumentCaptor.forClass(Reservation.class);
        var base = request();

        service.bookFlight(new ReservationRequest(base.flightId(), base.passenger(), base.cabinClass(), null,
                "stranger@example.com"));

        verify(reservationRepository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getContactEmail()).isEqualTo("pax@test.local");
        verify(bookingEvents).booked(any(), org.mockito.ArgumentMatchers.argThat(list ->
                "pax@test.local".equals(list.get(0).reservation().getContactEmail())));
    }

    @Test
    void aContactEmailGivenByAPassengerForAGroupIsIgnoredForTheirAccountsEmail() {
        when(reservationRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(reservationMapper.toResponse(any())).thenReturn(new com.basarsy.skyline.reservation.dto.ReservationResponse());
        var saved = org.mockito.ArgumentCaptor.forClass(Reservation.class);

        service.bookGroup(new com.basarsy.skyline.reservation.dto.GroupReservationRequest(
                List.of(request().passenger(), new PassengerRequest("Bo", "Lovelace", "P456", LocalDate.of(2015, 1, 1), "TR")),
                List.of(new com.basarsy.skyline.reservation.dto.GroupReservationRequest.Leg(FLIGHT_ID, CabinClass.ECONOMY, null)),
                null, null, "stranger@example.com"));

        verify(reservationRepository, org.mockito.Mockito.times(2)).saveAndFlush(saved.capture());
        assertThat(saved.getAllValues()).extracting(Reservation::getContactEmail).containsOnly("pax@test.local");
        verify(bookingEvents).booked(any(), org.mockito.ArgumentMatchers.argThat(list -> list.size() == 2
                && list.stream().allMatch(booked -> "pax@test.local".equals(booked.reservation().getContactEmail()))));
    }

    @Test
    void aContactEmailGivenByStaffIsKept() {
        signInAs("agent@skyline.test", "ROLE_STAFF");
        when(reservationRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(reservationMapper.toResponse(any())).thenReturn(new com.basarsy.skyline.reservation.dto.ReservationResponse());
        var saved = org.mockito.ArgumentCaptor.forClass(Reservation.class);
        var base = request();

        service.bookFlight(new ReservationRequest(base.flightId(), base.passenger(), base.cabinClass(), null,
                " family@example.com "));

        verify(reservationRepository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getContactEmail()).isEqualTo("family@example.com");
    }

    @Test
    void aStaffBookingWithoutAContactEmailGoesToTheStaffAccountsEmail() {
        signInAs("agent@skyline.test", "ROLE_ADMIN");
        when(reservationRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(reservationMapper.toResponse(any())).thenReturn(new com.basarsy.skyline.reservation.dto.ReservationResponse());
        var saved = org.mockito.ArgumentCaptor.forClass(Reservation.class);

        service.bookFlight(request());

        verify(reservationRepository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getContactEmail()).isEqualTo("agent@skyline.test");
    }

    @Test
    void aBookingThatFailsAnnouncesNothing() {
        when(reservationRepository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("dup"));

        assertThatThrownBy(() -> service.bookFlight(request())).isInstanceOf(DataIntegrityViolationException.class);

        org.mockito.Mockito.verifyNoInteractions(bookingEvents);
    }

    @Test
    void aCancellationIsAnnounced() {
        Reservation reservation = existingReservation();
        when(reservationRepository.findById(reservation.getId())).thenReturn(Optional.of(reservation));

        service.cancelReservation(reservation.getId());

        verify(bookingEvents).cancelled(org.mockito.ArgumentMatchers.eq(reservation), any());
    }

    @Test
    void cancellationReleasesTheClaimOnlyAfterCommit() {
        Reservation reservation = existingReservation();
        UUID claim = UUID.randomUUID();
        reservation.setSeatClaimId(claim);
        when(reservationRepository.findById(reservation.getId())).thenReturn(Optional.of(reservation));

        service.cancelReservation(reservation.getId());
        verify(scheduleClient, never()).releaseSeat(any(), any());

        completeTransaction(TransactionSynchronization.STATUS_COMMITTED);

        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.CANCELLED);
        verify(scheduleClient).releaseSeat(FLIGHT_ID, claim);
        verify(scheduleClient, never()).incrementSeat(any());
    }

    @Test
    void aBookingFromBeforeClaimsGivesItsSeatBackWithAnIncrement() {
        Reservation reservation = existingReservation(); // no claim id
        when(reservationRepository.findById(reservation.getId())).thenReturn(Optional.of(reservation));

        service.cancelReservation(reservation.getId());
        completeTransaction(TransactionSynchronization.STATUS_COMMITTED);

        verify(scheduleClient).incrementSeat(FLIGHT_ID);
        verify(scheduleClient, never()).releaseSeat(any(), any());
    }

    @Test
    void cancellationThatRollsBackDoesNotReleaseTheSeat() {
        Reservation reservation = existingReservation();
        reservation.setSeatClaimId(UUID.randomUUID());
        when(reservationRepository.findById(reservation.getId())).thenReturn(Optional.of(reservation));

        service.cancelReservation(reservation.getId());
        completeTransaction(TransactionSynchronization.STATUS_ROLLED_BACK);

        verify(scheduleClient, never()).releaseSeat(any(), any());
        verify(scheduleClient, never()).incrementSeat(any());
    }

    @Test
    void aReservationOnACancelledFlightIsCancelledAsTheAirlineCancelsItsBookingsWithoutReleasingTheSeat() {
        // Committed after the flight's cancellation event was handled, so the event left it CONFIRMED.
        Reservation reservation = existingReservation();
        reservation.setSeatClaimId(UUID.randomUUID());
        when(reservationRepository.findById(reservation.getId())).thenReturn(Optional.of(reservation));
        when(scheduleClient.getFlight(FLIGHT_ID)).thenReturn(flightIn(FLIGHT_ID, FlightStatus.CANCELLED));

        service.cancelReservation(reservation.getId());
        completeTransaction(TransactionSynchronization.STATUS_COMMITTED);

        verify(flightCancellations).cancelAllOnFlight(FLIGHT_ID);
        verify(scheduleClient, never()).releaseSeat(any(), any());
        verify(scheduleClient, never()).incrementSeat(any());
    }

    @Test
    void aReservationOnABoardingOrDepartedFlightStillCannotBeCancelled() {
        for (FlightStatus status : List.of(FlightStatus.BOARDING, FlightStatus.DEPARTED, FlightStatus.ARRIVED)) {
            Reservation reservation = existingReservation();
            when(reservationRepository.findById(reservation.getId())).thenReturn(Optional.of(reservation));
            when(scheduleClient.getFlight(FLIGHT_ID)).thenReturn(flightIn(FLIGHT_ID, status));

            assertThatThrownBy(() -> service.cancelReservation(reservation.getId()))
                    .isInstanceOfSatisfying(com.basarsy.skyline.common.exception.SkylineException.class, ex -> {
                        assertThat(ex.getStatus()).isEqualTo(org.springframework.http.HttpStatus.BAD_REQUEST);
                        assertThat(ex.getMessage())
                                .isEqualTo("Cannot cancel reservation for a flight that has departed or is boarding");
                    });
            assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.CONFIRMED);
        }
        verify(flightCancellations, never()).cancelAllOnFlight(any());
    }

    @Test
    void aBookingWhoseFlightIsCancelledAfterItsSeatIsClaimedIsRefusedAndTheClaimGivenBack() {
        when(reservationRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(reservationMapper.toResponse(any())).thenReturn(new com.basarsy.skyline.reservation.dto.ReservationResponse());
        cancelFlightOnceClaimed(FLIGHT_ID);

        assertThatThrownBy(() -> service.bookFlight(request()))
                .isInstanceOfSatisfying(com.basarsy.skyline.common.exception.SkylineException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(org.springframework.http.HttpStatus.CONFLICT))
                .hasMessage("This flight was cancelled while it was being booked");
        var claim = org.mockito.ArgumentCaptor.forClass(ScheduleClient.SeatClaims.class);
        verify(scheduleClient).claimSeats(org.mockito.ArgumentMatchers.eq(FLIGHT_ID), claim.capture());
        org.mockito.Mockito.verifyNoInteractions(bookingEvents);

        completeTransaction(TransactionSynchronization.STATUS_ROLLED_BACK);

        verify(scheduleClient).releaseSeats(FLIGHT_ID, claim.getValue());
    }

    @Test
    void aGroupBookingIsRefusedWhenAnyLegIsCancelledAfterItsSeatsAreClaimedAndEveryLegsClaimsAreGivenBack() {
        UUID returnFlight = UUID.randomUUID();
        when(scheduleClient.getFlight(returnFlight)).thenReturn(flightIn(returnFlight, FlightStatus.SCHEDULED));
        when(reservationRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(reservationMapper.toResponse(any())).thenReturn(new com.basarsy.skyline.reservation.dto.ReservationResponse());
        // The outbound leg's flight is cancelled once its seats are claimed, while the return leg is booked.
        cancelFlightOnceClaimed(FLIGHT_ID);

        assertThatThrownBy(() -> service.bookGroup(new com.basarsy.skyline.reservation.dto.GroupReservationRequest(
                List.of(request().passenger()),
                List.of(new com.basarsy.skyline.reservation.dto.GroupReservationRequest.Leg(FLIGHT_ID, CabinClass.ECONOMY, null),
                        new com.basarsy.skyline.reservation.dto.GroupReservationRequest.Leg(returnFlight, CabinClass.ECONOMY, null)),
                List.of())))
                .hasMessage("This flight was cancelled while it was being booked");
        var outbound = org.mockito.ArgumentCaptor.forClass(ScheduleClient.SeatClaims.class);
        var inbound = org.mockito.ArgumentCaptor.forClass(ScheduleClient.SeatClaims.class);
        verify(scheduleClient).claimSeats(org.mockito.ArgumentMatchers.eq(FLIGHT_ID), outbound.capture());
        verify(scheduleClient).claimSeats(org.mockito.ArgumentMatchers.eq(returnFlight), inbound.capture());
        org.mockito.Mockito.verifyNoInteractions(bookingEvents);

        completeTransaction(TransactionSynchronization.STATUS_ROLLED_BACK);

        verify(scheduleClient).releaseSeats(FLIGHT_ID, outbound.getValue());
        verify(scheduleClient).releaseSeats(returnFlight, inbound.getValue());
    }

    /** The schedule service cancels the flight right after it grants the seat claim (before the booking commits). */
    private void cancelFlightOnceClaimed(UUID flightId) {
        org.mockito.Mockito.doAnswer(inv -> {
            when(scheduleClient.getFlight(flightId)).thenReturn(flightIn(flightId, FlightStatus.CANCELLED));
            return null;
        }).when(scheduleClient).claimSeats(org.mockito.ArgumentMatchers.eq(flightId), any());
    }

    private static FlightResponse flightIn(UUID flightId, FlightStatus status) {
        return FlightResponse.builder().id(flightId).status(status).availableSeats(100).basePrice(BigDecimal.TEN)
                .departureTime(NOW.plusDays(2)).build();
    }

    @Test
    void pnrLookupWithoutCredentialsOrLastNameLooksLikeUnknownPnr() {
        Reservation reservation = existingReservation(UUID.randomUUID());
        when(reservationRepository.findByPnr("ABC234")).thenReturn(Optional.of(reservation));
        SecurityContextHolder.clearContext();

        assertThatThrownBy(() -> service.getReservationByPnr("abc234", null))
                .isInstanceOf(com.basarsy.skyline.common.exception.ResourceNotFoundException.class)
                .hasMessage("Reservation not found");
        assertThatThrownBy(() -> service.getReservationByPnr("abc234", "Wrong"))
                .isInstanceOf(com.basarsy.skyline.common.exception.ResourceNotFoundException.class)
                .hasMessage("Reservation not found");
    }

    @Test
    void pnrLookupWithMatchingLastNameIsRedacted() {
        Reservation reservation = existingReservation(UUID.randomUUID());
        when(reservationRepository.findByPnr("ABC234")).thenReturn(Optional.of(reservation));
        when(reservationMapper.toResponse(reservation)).thenReturn(responseWithPassenger(reservation));
        SecurityContextHolder.clearContext();

        var response = service.getReservationByPnr("ABC234", "  lovelace ");

        assertThat(response.getPassenger().passportNumber()).isEqualTo("******789");
        assertThat(response.getPassenger().dateOfBirth()).isNull();
        assertThat(response.getPassenger().userId()).isNull();
        assertThat(response.getContactEmail()).as("no contact email in the public view").isNull();
    }

    @Test
    void pnrLookupByOwnerIsNotRedacted() {
        Reservation reservation = existingReservation(USER_ID);
        when(reservationRepository.findByPnr("ABC234")).thenReturn(Optional.of(reservation));
        when(reservationMapper.toResponse(reservation)).thenReturn(responseWithPassenger(reservation));

        var response = service.getReservationByPnr("ABC234", null);

        assertThat(response.getPassenger().passportNumber()).isEqualTo("P12345789");
    }

    @Test
    void pnrLookupByInternalServiceIsNotRedacted() {
        Reservation reservation = existingReservation(UUID.randomUUID());
        when(reservationRepository.findByPnr("ABC234")).thenReturn(Optional.of(reservation));
        when(reservationMapper.toResponse(reservation)).thenReturn(responseWithPassenger(reservation));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "internal-service", null, List.of(new SimpleGrantedAuthority("ROLE_SERVICE"))));

        var response = service.getReservationByPnr("ABC234", null);

        assertThat(response.getPassenger().passportNumber()).isEqualTo("P12345789");
        assertThat(response.getPassenger().userId()).isEqualTo(reservation.getPassenger().getUserId());
    }

    @Test
    void priceIsRoundedToCents() {
        // 99.99 x 2.5 (business) x 1.15 (over 80% full) = 287.47125
        FlightResponse busyFlight = FlightResponse.builder().id(FLIGHT_ID).status(FlightStatus.SCHEDULED)
                .departureTime(NOW.plusDays(2))
                .availableSeats(30).basePrice(new BigDecimal("99.99")) // 150 of 180 booked
                .aircraft(new com.basarsy.skyline.reservation.client.dto.AircraftResponse(UUID.randomUUID(), "TC-TEST",
                        new com.basarsy.skyline.reservation.client.dto.AircraftTypeSummary(
                                UUID.randomUUID(), "Airbus", "A320", 180), null, 2020))
                .build();
        when(scheduleClient.getFlight(FLIGHT_ID)).thenReturn(busyFlight);
        when(reservationRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(reservationMapper.toResponse(any())).thenReturn(new com.basarsy.skyline.reservation.dto.ReservationResponse());
        var saved = org.mockito.ArgumentCaptor.forClass(Reservation.class);

        service.bookFlight(new ReservationRequest(FLIGHT_ID,
                new PassengerRequest("Ada", "Lovelace", "P123", LocalDate.of(1990, 1, 1), "TR"), CabinClass.BUSINESS));

        verify(reservationRepository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getTotalPrice()).isEqualTo(new BigDecimal("287.47"));
    }

    @Test
    void anInternalServiceCallerIsForbiddenNotAServerError() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "internal-service", null, List.of(new SimpleGrantedAuthority("ROLE_SERVICE"))));

        assertThatThrownBy(() -> service.getMyReservations(org.springframework.data.domain.Pageable.unpaged()))
                .isInstanceOfSatisfying(com.basarsy.skyline.common.exception.SkylineException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN));
    }

    @Test
    void myTripsFetchEachFlightOnceHoweverManyReservationsAreOnIt() {
        Reservation ada = existingReservation();
        Reservation alan = existingReservation();
        Reservation returnLeg = existingReservation();
        UUID returnFlight = UUID.randomUUID();
        returnLeg.setFlightId(returnFlight);
        when(reservationRepository.findByPassenger_UserId(org.mockito.ArgumentMatchers.eq(USER_ID), any()))
                .thenReturn(new org.springframework.data.domain.PageImpl<>(List.of(ada, alan, returnLeg)));
        when(reservationMapper.toResponse(any()))
                .thenAnswer(inv -> new com.basarsy.skyline.reservation.dto.ReservationResponse());

        var trips = service.getMyReservations(org.springframework.data.domain.PageRequest.of(0, 50));

        assertThat(trips.getContent()).hasSize(3);
        assertThat(trips.getContent().get(1).getFlight().getId()).isEqualTo(FLIGHT_ID);
        verify(scheduleClient, org.mockito.Mockito.times(1)).getFlight(FLIGHT_ID);
        verify(scheduleClient, org.mockito.Mockito.times(1)).getFlight(returnFlight);
    }

    @Test
    void myTripsAreReadFiftyAtMostPerPage() {
        when(reservationRepository.findByPassenger_UserId(org.mockito.ArgumentMatchers.eq(USER_ID), any()))
                .thenReturn(org.springframework.data.domain.Page.empty());

        service.getMyReservations(org.springframework.data.domain.PageRequest.of(3, 2000,
                org.springframework.data.domain.Sort.by("bookedAt").descending()));

        var pageable = org.mockito.ArgumentCaptor.forClass(org.springframework.data.domain.Pageable.class);
        verify(reservationRepository).findByPassenger_UserId(org.mockito.ArgumentMatchers.eq(USER_ID),
                pageable.capture());
        assertThat(pageable.getValue().getPageSize()).isEqualTo(50);
        assertThat(pageable.getValue().getPageNumber()).isEqualTo(3);
        assertThat(pageable.getValue().getSort()).isEqualTo(
                org.springframework.data.domain.Sort.by("bookedAt").descending());
    }

    @Test
    void aTripWhoseFlightCannotBeReadIsStillListedWithoutIt() {
        when(reservationRepository.findByPassenger_UserId(org.mockito.ArgumentMatchers.eq(USER_ID), any()))
                .thenReturn(new org.springframework.data.domain.PageImpl<>(List.of(existingReservation())));
        when(reservationMapper.toResponse(any()))
                .thenAnswer(inv -> new com.basarsy.skyline.reservation.dto.ReservationResponse());
        when(scheduleClient.getFlight(FLIGHT_ID)).thenThrow(new RuntimeException("Read timed out"));

        var trips = service.getMyReservations(org.springframework.data.domain.PageRequest.of(0, 50));

        assertThat(trips.getContent()).singleElement().satisfies(trip -> assertThat(trip.getFlight()).isNull());
    }

    @Test
    void anAnonymousCallerIsUnauthenticated() {
        SecurityContextHolder.getContext().setAuthentication(new org.springframework.security.authentication
                .AnonymousAuthenticationToken("key", "anonymousUser", List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS"))));

        assertThatThrownBy(() -> service.getMyReservations(org.springframework.data.domain.Pageable.unpaged()))
                .isInstanceOfSatisfying(com.basarsy.skyline.common.exception.SkylineException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(org.springframework.http.HttpStatus.UNAUTHORIZED));
    }

    @Test
    void staffCanReadAnyReservationWithoutBeingAUser() {
        Reservation reservation = existingReservation(UUID.randomUUID());
        when(reservationRepository.findById(reservation.getId())).thenReturn(Optional.of(reservation));
        when(reservationMapper.toResponse(reservation)).thenReturn(responseWithPassenger(reservation));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "staff", null, List.of(new SimpleGrantedAuthority("ROLE_STAFF"))));

        assertThat(service.getReservation(reservation.getId())).isNotNull();
    }

    private static Reservation existingReservation(UUID ownerId) {
        Reservation reservation = existingReservation();
        reservation.getPassenger().setUserId(ownerId);
        reservation.getPassenger().setLastName("Lovelace");
        return reservation;
    }

    private static com.basarsy.skyline.reservation.dto.ReservationResponse responseWithPassenger(Reservation reservation) {
        var response = new com.basarsy.skyline.reservation.dto.ReservationResponse();
        response.setPassenger(new com.basarsy.skyline.reservation.dto.PassengerResponse(UUID.randomUUID(),
                reservation.getPassenger().getUserId(), "Ada", "Lovelace", "P12345789", LocalDate.of(1990, 1, 1), "TR"));
        response.setContactEmail("pax@test.local");
        return response;
    }

    private static void signInAs(String email, String role) {
        var principal = new SkylineUserDetails(UUID.randomUUID(), email, null, List.of(new SimpleGrantedAuthority(role)));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }

    private static ReservationRequest request() {
        return new ReservationRequest(FLIGHT_ID,
                new PassengerRequest("Ada", "Lovelace", "P123", LocalDate.of(1990, 1, 1), "TR"), CabinClass.ECONOMY);
    }

    private static Reservation existingReservation() {
        Passenger passenger = new Passenger();
        passenger.setUserId(USER_ID);
        Reservation reservation = new Reservation();
        reservation.setId(UUID.randomUUID());
        reservation.setFlightId(FLIGHT_ID);
        reservation.setPassenger(passenger);
        reservation.setStatus(ReservationStatus.CONFIRMED);
        return reservation;
    }

    /** What Spring's transaction manager does at the end of a transaction. */
    private static void completeTransaction(int status) {
        List<TransactionSynchronization> synchronizations = TransactionSynchronizationManager.getSynchronizations();
        if (status == TransactionSynchronization.STATUS_COMMITTED) {
            synchronizations.forEach(TransactionSynchronization::afterCommit);
        }
        synchronizations.forEach(s -> s.afterCompletion(status));
    }
}
