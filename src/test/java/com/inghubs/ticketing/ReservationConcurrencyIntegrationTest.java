package com.inghubs.ticketing;

import com.inghubs.ticketing.auth.Role;
import com.inghubs.ticketing.auth.User;
import com.inghubs.ticketing.auth.UserPrincipal;
import com.inghubs.ticketing.auth.UserRepository;
import com.inghubs.ticketing.common.BusinessConflictException;
import com.inghubs.ticketing.event.Event;
import com.inghubs.ticketing.event.EventRepository;
import com.inghubs.ticketing.reservation.ReservationRepository;
import com.inghubs.ticketing.reservation.ReservationService;
import com.inghubs.ticketing.reservation.dto.ReservationDtos.CreateReservationRequest;
import com.inghubs.ticketing.reservation.dto.ReservationDtos.ReservationResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class ReservationConcurrencyIntegrationTest {

    @Autowired
    private ReservationService reservationService;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ReservationRepository reservationRepository;

    private UUID publishedEventId;
    private UserPrincipal customerPrincipal;

    @BeforeEach
    void setUp() {
        reservationRepository.deleteAll();
        eventRepository.deleteAll();

        User organizer = userRepository.findByEmail("organizer@inghubs.com").orElseThrow();
        User customer = userRepository.findByEmail("customer@inghubs.com").orElseThrow();
        customerPrincipal = new UserPrincipal(customer.getId(), customer.getEmail(), Set.of(Role.CUSTOMER));

        Event event = new Event(
                organizer.getId(),
                "ING Hubs Architecture Summit",
                "Vadistanbul Arena",
                Instant.now().plus(7, ChronoUnit.DAYS),
                Instant.now().plus(7, ChronoUnit.DAYS).plus(3, ChronoUnit.HOURS),
                10 // Toplam 10 koltuk kapasitesi
        );
        event.publish();
        publishedEventId = eventRepository.save(event).getId();
    }

    @Test
    void shouldPreventOversellingUnderHighConcurrency() throws InterruptedException {
        int totalThreads = 30; // 10 koltuk için 30 paralel kullanıcı
        ExecutorService executor = Executors.newFixedThreadPool(totalThreads);
        CountDownLatch readyLatch = new CountDownLatch(totalThreads);
        CountDownLatch startLatch = new CountDownLatch(1);

        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger conflictCount = new AtomicInteger(0);
        List<Future<?>> futures = new ArrayList<>();

        for (int i = 0; i < totalThreads; i++) {
            final String idempotencyKey = "concurrent-key-" + i;
            futures.add(executor.submit(() -> {
                readyLatch.countDown();
                try {
                    startLatch.await(); // Tüm thread'leri aynı milisaniyede başlat
                    reservationService.createReservation(
                            publishedEventId,
                            idempotencyKey,
                            new CreateReservationRequest(1),
                            customerPrincipal
                    );
                    successCount.incrementAndGet();
                } catch (BusinessConflictException ex) {
                    conflictCount.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }));
        }

        readyLatch.await();
        startLatch.countDown(); // Yarışı başlat

        for (Future<?> f : futures) {
            try {
                f.get(15, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }
        executor.shutdown();

        int totalReservedSeats = reservationRepository.sumActiveSeatsByEventId(publishedEventId);
        assertThat(successCount.get()).isEqualTo(10);
        assertThat(conflictCount.get()).isEqualTo(20);
        assertThat(totalReservedSeats).isEqualTo(10);
    }

    @Test
    void shouldReturnSameResponseForDuplicateIdempotencyKey() {
        String key = "idem-key-" + UUID.randomUUID();
        CreateReservationRequest req = new CreateReservationRequest(2);

        ReservationResponse first = reservationService.createReservation(publishedEventId, key, req, customerPrincipal);
        ReservationResponse second = reservationService.createReservation(publishedEventId, key, req, customerPrincipal);

        assertThat(second.id()).isEqualTo(first.id());
        assertThat(reservationRepository.sumActiveSeatsByEventId(publishedEventId)).isEqualTo(2);
    }

    @Test
    void shouldRejectSameIdempotencyKeyWithDifferentPayload() {
        String key = "idem-mismatch-" + UUID.randomUUID();

        reservationService.createReservation(publishedEventId, key, new CreateReservationRequest(1), customerPrincipal);

        assertThatThrownBy(() -> reservationService.createReservation(
                publishedEventId, key, new CreateReservationRequest(3), customerPrincipal))
                .isInstanceOf(BusinessConflictException.class)
                .hasMessageContaining("different request payload");
    }
}