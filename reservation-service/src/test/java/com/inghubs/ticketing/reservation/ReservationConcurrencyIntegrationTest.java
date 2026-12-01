package com.inghubs.ticketing.reservation;

import com.inghubs.ticketing.common.BusinessConflictException;
import com.inghubs.ticketing.reservation.dto.ReservationDtos.CreateReservationRequest;
import com.inghubs.ticketing.reservation.dto.ReservationDtos.ReservationResponse;
import com.inghubs.ticketing.security.UserPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Real threads against a real database (H2): many customers try to book the same event at the
 * same instant. A shared start latch maximizes contention on the optimistic lock.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(ReservationTestData.class)
class ReservationConcurrencyIntegrationTest {

    @Autowired
    private ReservationService reservationService;

    @Autowired
    private ReservationRepository reservationRepository;

    @Autowired
    private ReservationTestData testData;

    @Test
    void neverOversellsWhenManyCustomersCompeteForLastSeats() throws Exception {
        int capacity = 10;
        int customers = 40;
        UUID eventId = testData.publishedEvent(capacity);

        Outcome outcome = runConcurrently(customers, i -> () -> reservationService.createReservation(
                eventId, UUID.randomUUID().toString(), new CreateReservationRequest(1), customer()));

        assertThat(reservationRepository.sumActiveSeatsByEventId(eventId, Instant.now())).isEqualTo(capacity);
        assertThat(outcome.successes.get()).isEqualTo(capacity);
        assertThat(outcome.rejected.get()).isEqualTo(customers - capacity);
        assertThat(outcome.unexpected).isEmpty();
    }

    @Test
    void neverOversellsWithMultiSeatRequests() throws Exception {
        int capacity = 10;
        UUID eventId = testData.publishedEvent(capacity);

        Outcome outcome = runConcurrently(20, i -> () -> reservationService.createReservation(
                eventId, UUID.randomUUID().toString(), new CreateReservationRequest(3), customer()));

        // 3 + 3 + 3 = 9 fits, a fourth 3-seat booking would need 12.
        assertThat(reservationRepository.sumActiveSeatsByEventId(eventId, Instant.now())).isEqualTo(9);
        assertThat(outcome.successes.get()).isEqualTo(3);
        assertThat(outcome.unexpected).isEmpty();
    }

    @Test
    void concurrentDuplicatesWithSameIdempotencyKeyCreateExactlyOneReservation() throws Exception {
        UUID eventId = testData.publishedEvent(100);
        UserPrincipal sameCustomer = customer();
        String sameKey = UUID.randomUUID().toString();
        List<UUID> returnedIds = Collections.synchronizedList(new ArrayList<>());

        Outcome outcome = runConcurrently(15, i -> () -> {
            ReservationResponse response = reservationService.createReservation(
                    eventId, sameKey, new CreateReservationRequest(2), sameCustomer);
            returnedIds.add(response.id());
            return response;
        });

        assertThat(reservationRepository.sumActiveSeatsByEventId(eventId, Instant.now())).isEqualTo(2);
        assertThat(Set.copyOf(returnedIds)).hasSize(1);
        // Duplicates either replay the stored response or are told the original is still in progress.
        assertThat(outcome.successes.get() + outcome.rejected.get()).isEqualTo(15);
        assertThat(outcome.unexpected).isEmpty();
    }

    private static UserPrincipal customer() {
        UUID id = UUID.randomUUID();
        return new UserPrincipal(id, id + "@test.local", "CUSTOMER");
    }

    private Outcome runConcurrently(int threads, TaskFactory factory) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        Outcome outcome = new Outcome();
        List<Future<?>> futures = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            Callable<ReservationResponse> task = factory.create(i);
            futures.add(executor.submit(() -> {
                ready.countDown();
                start.await();
                try {
                    task.call();
                    outcome.successes.incrementAndGet();
                } catch (BusinessConflictException | OptimisticLockingFailureException expected) {
                    outcome.rejected.incrementAndGet();
                } catch (Exception other) {
                    outcome.unexpected.add(other);
                }
                return null;
            }));
        }

        assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
        start.countDown();
        for (Future<?> future : futures) {
            future.get(60, TimeUnit.SECONDS);
        }
        executor.shutdown();
        return outcome;
    }

    @FunctionalInterface
    private interface TaskFactory {
        Callable<ReservationResponse> create(int index);
    }

    private static final class Outcome {
        final AtomicInteger successes = new AtomicInteger();
        final AtomicInteger rejected = new AtomicInteger();
        final List<Exception> unexpected = Collections.synchronizedList(new ArrayList<>());
    }
}
