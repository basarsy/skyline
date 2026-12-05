package com.basarsy.skyline.notification.service;

import com.basarsy.skyline.notification.repository.Recipient;
import com.basarsy.skyline.notification.repository.RecipientRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * "Check-in is open": once per booking and flight, when the check-in window (48h → 1h before the scheduled
 * departure, the check-in service's rule) opens. A booking made inside the window is reminded right away.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CheckInReminders {

    static final Duration OPENS_BEFORE = Duration.ofHours(48);
    static final Duration CLOSES_BEFORE = Duration.ofHours(1);
    static final int BATCH = 200;

    private final RecipientRepository recipients;
    private final Inbox inbox;
    private final Clock clock;
    private final TransactionOperations transactions;

    @Scheduled(fixedDelayString = "${skyline.notification.check-in-reminder-interval}")
    void run() {
        send();
    }

    /**
     * Reminds one batch of due bookings and returns how many reservations it covered. The claim, the messages
     * and marking them reminded share one transaction (opened here, not by a proxy: the scheduler calls this
     * from {@link #run()} on the bean itself).
     */
    public int send() {
        Integer reminded = transactions.execute(status -> {
            List<Recipient> claimed = recipients.claimDueReminders(LocalDateTime.now(clock), OPENS_BEFORE,
                    CLOSES_BEFORE, BATCH);
            List<List<Recipient>> bookings = FlightChangeHandler.groupBy(claimed,
                    r -> r.bookingId() + ":" + r.flightId());
            // A full batch may have cut its last booking short: it waits for the next run, whole (one reminder
            // per booking, whose key would drop the rest of it). A booking has far fewer than BATCH on a flight.
            if (claimed.size() == BATCH && bookings.size() > 1) {
                bookings = bookings.subList(0, bookings.size() - 1);
            }
            List<Recipient> due = bookings.stream().flatMap(List::stream).toList();
            for (List<Recipient> booking : bookings) {
                Recipient first = booking.get(0);
                Message message = Messages.checkInOpen(booking, "/checkin/" + first.pnr());
                // The departure is part of the key: a reminder re-armed by a reschedule is a new message.
                String key = "check-in:" + first.bookingId() + ":" + first.flightId() + ":" + first.departureTime();
                inbox.toUser(first.userId(), message, key);
                inbox.toEmail(first.contactEmail(), message, key);
            }
            recipients.markReminded(due.stream().map(Recipient::reservationId).toList());
            return due.size();
        });
        int count = reminded == null ? 0 : reminded;
        if (count > 0) {
            log.info("Sent check-in reminders for {} reservation(s)", count);
        }
        return count;
    }
}
