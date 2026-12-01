package com.inghubs.ticketing.reservation;

import com.inghubs.ticketing.audit.AuditAction;
import com.inghubs.ticketing.audit.AuditResourceType;
import com.inghubs.ticketing.audit.AuditService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.Limit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

/**
 * Formally cancels PENDING reservations whose hold has expired and announces the released seats
 * (outbox → event-service's seat counter). Seats are already free for new bookings from
 * {@code expiresAt} on, because the seat count ignores expired holds; this job makes the state
 * explicit, audited and visible to other services.
 * <p>
 * Each reservation is expired in its own short transaction, so one conflict does not roll back
 * the batch. Running on several instances at once is safe: {@code @Version} lets only one of
 * them change a reservation, and the event-service consumer deduplicates the message.
 */
@Component
public class ReservationHoldExpiryJob {

    static final String SYSTEM_ACTOR = "SYSTEM";
    private static final Logger log = LoggerFactory.getLogger(ReservationHoldExpiryJob.class);
    private static final int BATCH_SIZE = 100;

    private final ReservationRepository reservationRepository;
    private final ReservationBookingService bookingService;
    private final AuditService auditService;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    public ReservationHoldExpiryJob(ReservationRepository reservationRepository,
                                    ReservationBookingService bookingService,
                                    AuditService auditService,
                                    PlatformTransactionManager transactionManager,
                                    Clock clock) {
        this.reservationRepository = reservationRepository;
        this.bookingService = bookingService;
        this.auditService = auditService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${app.reservation.expiry-sweep-interval-ms:30000}")
    public void run() {
        int expired = expireStaleHolds();
        if (expired > 0) {
            log.info("Expired {} reservation hold(s)", expired);
        }
    }

    /** Expires all holds that are due now; returns how many were expired. */
    public int expireStaleHolds() {
        int total = 0;
        List<UUID> batch;
        int expiredInBatch;
        do {
            batch = reservationRepository.findExpiredHoldIds(clock.instant(), Limit.of(BATCH_SIZE));
            expiredInBatch = 0;
            for (UUID id : batch) {
                if (expireOne(id)) {
                    expiredInBatch++;
                }
            }
            total += expiredInBatch;
            // Stop when the backlog is drained, or when a full batch made no progress (avoids spinning).
        } while (batch.size() == BATCH_SIZE && expiredInBatch > 0);
        return total;
    }

    private boolean expireOne(UUID reservationId) {
        try {
            return Boolean.TRUE.equals(transactionTemplate.execute(status -> {
                Reservation reservation = reservationRepository.findById(reservationId).orElse(null);
                if (reservation == null || !reservation.expireHold(clock.instant())) {
                    return false;
                }
                reservationRepository.saveAndFlush(reservation);
                bookingService.publishLifecycleEvent(reservation, null);
                auditService.record(SYSTEM_ACTOR, AuditAction.RESERVATION_EXPIRED,
                        AuditResourceType.RESERVATION, reservationId);
                return true;
            }));
        } catch (OptimisticLockingFailureException ex) {
            // Confirmed, cancelled or expired concurrently by someone else: nothing left to do.
            log.debug("Reservation {} changed concurrently, skipping expiry", reservationId);
            return false;
        }
    }
}
