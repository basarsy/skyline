package com.basarsy.skyline.reservation.listener;

import com.basarsy.skyline.reservation.client.dto.FlightCancelledEvent;
import com.basarsy.skyline.reservation.entity.ReservationStatus;
import com.basarsy.skyline.reservation.repository.ReservationRepository;
import java.time.LocalDateTime;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Component
@RequiredArgsConstructor
public class FlightCancellationListener {

    private final ReservationRepository reservationRepository;
    private final com.basarsy.skyline.reservation.repository.ReservationAncillaryRepository ancillaryRepository;

    @Transactional
    @KafkaListener(topics = "${kafka.topic.flight-cancelled:skyline.flight.cancelled}", groupId = "reservation-service")
    public void handleFlightCancelled(FlightCancelledEvent event) {
        log.info("Handling flight cancellation event for flight: {}", event.flightId());
        cancelAllOnFlight(event.flightId());
    }

    /**
     * Cancels every reservation on a flight the airline cancelled and refunds their add-ons. Also used when a
     * passenger cancels a booking that committed after the flight's cancellation event was handled (the event
     * could not see it then). Repeating it changes nothing. Seats are not given back here: the schedule service
     * released every claim on the flight when it cancelled it.
     */
    @Transactional
    public void cancelAllOnFlight(UUID flightId) {
        LocalDateTime now = LocalDateTime.now();
        // The airline's cancellation: seat fees and bags are refunded on every fare.
        int refunded = ancillaryRepository.refundAllOnFlight(flightId, now);
        ancillaryRepository.recalculateTotalsOnFlight(flightId);
        int updated = reservationRepository.updateStatusByFlightId(flightId, ReservationStatus.CANCELLED, now);
        log.info("Refunded {} add-ons on cancelled flight {}", refunded, flightId);

        log.info("Updated {} reservations to CANCELLED for flight: {}", updated, flightId);
    }
}
