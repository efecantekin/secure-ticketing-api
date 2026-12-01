package com.inghubs.ticketing.reservation;

import com.inghubs.ticketing.audit.AuditAction;
import com.inghubs.ticketing.audit.AuditLog;
import com.inghubs.ticketing.audit.AuditLogRepository;
import com.inghubs.ticketing.events.TicketingEvents;
import com.inghubs.ticketing.outbox.OutboxEvent;
import com.inghubs.ticketing.outbox.OutboxEventRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Reservation endpoints through the real security chain on H2: roles, ownership, the
 * Idempotency-Key contract, the reservation state machine and its outbox/audit side effects.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(ReservationTestData.class)
class ReservationApiIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ReservationTestData testData;

    @Autowired
    private ReservationRepository reservationRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    private final UUID customerId = UUID.randomUUID();
    private final String customer = TestTokens.bearer(customerId, "CUSTOMER");
    private final String otherCustomer = TestTokens.bearer(UUID.randomUUID(), "CUSTOMER");
    private final String organizer = TestTokens.bearer(UUID.randomUUID(), "ORGANIZER");
    private final String admin = TestTokens.bearer(UUID.randomUUID(), "ADMIN");

    // ---- Create + idempotency ----------------------------------------------------------

    @Test
    void customerCreatesPendingReservation() throws Exception {
        UUID eventId = testData.publishedEvent(10);

        String id = idOf(reserve(customer, eventId, "key-" + UUID.randomUUID(), 2)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.seats").value(2))
                .andExpect(jsonPath("$.userId").value(customerId.toString()))
                .andReturn().getResponse().getContentAsString());

        assertThat(auditLogRepository.findByResourceIdOrderByCreatedAtAsc(id))
                .extracting(AuditLog::getAction).containsExactly(AuditAction.RESERVATION_CREATED);
        assertThat(lifecycleMessagesFor(id)).hasSize(1);
    }

    @Test
    void sameIdempotencyKeyAndPayloadReturnsTheOriginalReservation() throws Exception {
        UUID eventId = testData.publishedEvent(10);
        String key = UUID.randomUUID().toString();

        String first = idOf(reserve(customer, eventId, key, 2).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());
        String replay = idOf(reserve(customer, eventId, key, 2).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());

        assertThat(replay).isEqualTo(first);
        assertThat(reservationRepository.sumActiveSeatsByEventId(eventId, Instant.now())).isEqualTo(2);
    }

    @Test
    void sameIdempotencyKeyWithDifferentPayloadIsRejected() throws Exception {
        UUID eventId = testData.publishedEvent(10);
        String key = UUID.randomUUID().toString();
        reserve(customer, eventId, key, 2).andExpect(status().isCreated());

        reserve(customer, eventId, key, 3)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Idempotency-Key was already used with a different request payload."));
        assertThat(reservationRepository.sumActiveSeatsByEventId(eventId, Instant.now())).isEqualTo(2);
    }

    @Test
    void idempotencyKeysAreScopedPerUser() throws Exception {
        UUID eventId = testData.publishedEvent(10);
        String sharedKey = UUID.randomUUID().toString();

        reserve(customer, eventId, sharedKey, 1).andExpect(status().isCreated());
        reserve(otherCustomer, eventId, sharedKey, 1).andExpect(status().isCreated());

        assertThat(reservationRepository.sumActiveSeatsByEventId(eventId, Instant.now())).isEqualTo(2);
    }

    @Test
    void failedRequestReleasesTheKeySoTheClientCanRetry() throws Exception {
        UUID eventId = testData.publishedEvent(1);
        String key = UUID.randomUUID().toString();

        reserve(customer, eventId, key, 2).andExpect(status().isConflict());
        testData.changeCapacity(eventId, 5);

        reserve(customer, eventId, key, 2).andExpect(status().isCreated());
    }

    @Test
    void missingIdempotencyKeyIsRejected() throws Exception {
        UUID eventId = testData.publishedEvent(10);

        mockMvc.perform(post("/api/events/{id}/reservations", eventId)
                        .header("Authorization", customer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"seats\": 1}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void overlongIdempotencyKeyIsRejected() throws Exception {
        reserve(customer, testData.publishedEvent(10), "k".repeat(129), 1).andExpect(status().isBadRequest());
    }

    @Test
    void seatCountIsValidated() throws Exception {
        reserve(customer, testData.publishedEvent(10), UUID.randomUUID().toString(), 0)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.validationErrors.seats").exists());
    }

    @Test
    void reservingMoreThanAvailableIsRejected() throws Exception {
        UUID eventId = testData.publishedEvent(3);

        reserve(customer, eventId, UUID.randomUUID().toString(), 4)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Insufficient seats available. Requested: 4, Available: 3"));
    }

    @Test
    void unpublishedEventCannotBeReserved() throws Exception {
        reserve(customer, testData.draftEvent(10), UUID.randomUUID().toString(), 1)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Cannot reserve seats for an unpublished event."));
    }

    @Test
    void endedEventCannotBeReserved() throws Exception {
        reserve(customer, testData.pastEvent(10), UUID.randomUUID().toString(), 1)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Cannot reserve seats for an event that has already ended."));
    }

    @Test
    void unknownEventReturns404() throws Exception {
        reserve(customer, UUID.randomUUID(), UUID.randomUUID().toString(), 1).andExpect(status().isNotFound());
    }

    // ---- Roles -------------------------------------------------------------------------

    @Test
    void organizerCannotReserveSeats() throws Exception {
        reserve(organizer, testData.publishedEvent(10), UUID.randomUUID().toString(), 1)
                .andExpect(status().isForbidden());
    }

    @Test
    void anonymousCallerIsRejected() throws Exception {
        mockMvc.perform(post("/api/events/{id}/reservations", UUID.randomUUID())
                        .header("Idempotency-Key", "k")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"seats\": 1}"))
                .andExpect(status().isUnauthorized());
    }

    // ---- Confirm / cancel ----------------------------------------------------------------

    @Test
    void ownerConfirmsAndCancelsReservation() throws Exception {
        String id = createdReservation(customer, testData.publishedEvent(10), 2);

        action(customer, id, "confirm").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CONFIRMED"));
        action(customer, id, "cancel").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));

        assertThat(auditLogRepository.findByResourceIdOrderByCreatedAtAsc(id))
                .extracting(AuditLog::getAction)
                .containsExactly(AuditAction.RESERVATION_CREATED, AuditAction.RESERVATION_CONFIRMED,
                        AuditAction.RESERVATION_CANCELLED);
    }

    @Test
    void cancellingReleasesSeatsForOtherCustomers() throws Exception {
        UUID eventId = testData.publishedEvent(2);
        String id = createdReservation(customer, eventId, 2);
        reserve(otherCustomer, eventId, UUID.randomUUID().toString(), 1).andExpect(status().isConflict());

        action(customer, id, "cancel").andExpect(status().isOk());

        reserve(otherCustomer, eventId, UUID.randomUUID().toString(), 2).andExpect(status().isCreated());
    }

    @Test
    void cancellingTwiceIsIdempotentAndReleasesSeatsOnlyOnce() throws Exception {
        String id = createdReservation(customer, testData.publishedEvent(10), 2);

        action(customer, id, "cancel").andExpect(status().isOk());
        action(customer, id, "cancel").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));

        assertThat(lifecycleMessagesFor(id)).filteredOn(payload -> payload.contains("CANCELLED")).hasSize(1);
    }

    @Test
    void cancelledReservationCannotBeConfirmed() throws Exception {
        String id = createdReservation(customer, testData.publishedEvent(10), 1);
        action(customer, id, "cancel").andExpect(status().isOk());

        action(customer, id, "confirm")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("A cancelled reservation cannot be confirmed."));
    }

    @Test
    void customerCannotManageSomeoneElsesReservation() throws Exception {
        String id = createdReservation(customer, testData.publishedEvent(10), 1);

        action(otherCustomer, id, "confirm").andExpect(status().isForbidden());
        action(otherCustomer, id, "cancel").andExpect(status().isForbidden());
        action(organizer, id, "cancel").andExpect(status().isForbidden());
    }

    @Test
    void adminCanManageAnyReservation() throws Exception {
        String id = createdReservation(customer, testData.publishedEvent(10), 1);

        action(admin, id, "cancel").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test
    void unknownReservationReturns404() throws Exception {
        action(customer, UUID.randomUUID().toString(), "confirm").andExpect(status().isNotFound());
    }

    // ---- helpers ---------------------------------------------------------------------------

    private ResultActions reserve(String token, UUID eventId, String key, int seats) throws Exception {
        return mockMvc.perform(post("/api/events/{id}/reservations", eventId)
                .header("Authorization", token)
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"seats\": " + seats + "}"));
    }

    private String createdReservation(String token, UUID eventId, int seats) throws Exception {
        return idOf(reserve(token, eventId, UUID.randomUUID().toString(), seats)
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());
    }

    private ResultActions action(String token, String reservationId, String action) throws Exception {
        return mockMvc.perform(post("/api/reservations/{id}/" + action, reservationId).header("Authorization", token));
    }

    private java.util.List<String> lifecycleMessagesFor(String reservationId) {
        return outboxEventRepository.findByTopicOrderByCreatedAtAsc(TicketingEvents.TOPIC_RESERVATION_LIFECYCLE)
                .stream()
                .map(OutboxEvent::getPayload)
                .filter(payload -> payload.contains(reservationId))
                .toList();
    }

    private String idOf(String json) {
        return objectMapper.readTree(json).get("id").asString();
    }
}
