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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** A PENDING reservation holds seats only for a limited time; nothing can hold seats forever. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(ReservationTestData.class)
class ReservationHoldExpiryIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ReservationTestData testData;

    @Autowired
    private ReservationHoldExpiryJob expiryJob;

    @Autowired
    private ReservationRepository reservationRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    private final String customer = TestTokens.bearer(UUID.randomUUID(), "CUSTOMER");
    private final String otherCustomer = TestTokens.bearer(UUID.randomUUID(), "CUSTOMER");

    @Test
    void newReservationExposesItsHoldDeadline() throws Exception {
        JsonNode body = json(reserve(customer, testData.publishedEvent(5), 1).andExpect(status().isCreated()));

        Instant createdAt = Instant.parse(body.get("createdAt").asString());
        Instant expiresAt = Instant.parse(body.get("expiresAt").asString());
        assertThat(Duration.between(createdAt, expiresAt)).isEqualTo(Duration.ofMinutes(15));
    }

    @Test
    void expiredHoldReleasesSeatsImmediatelyEvenBeforeTheSweeperRuns() throws Exception {
        UUID eventId = testData.publishedEvent(2);
        String abandoned = id(reserve(customer, eventId, 2).andExpect(status().isCreated()));
        reserve(otherCustomer, eventId, 1).andExpect(status().isConflict());

        testData.expireHold(UUID.fromString(abandoned));

        reserve(otherCustomer, eventId, 2).andExpect(status().isCreated());
    }

    @Test
    void expiredHoldCannotBeConfirmed() throws Exception {
        UUID eventId = testData.publishedEvent(2);
        String abandoned = id(reserve(customer, eventId, 2).andExpect(status().isCreated()));
        testData.expireHold(UUID.fromString(abandoned));
        reserve(otherCustomer, eventId, 2).andExpect(status().isCreated());

        // Confirming now would oversell: the seats were already given to someone else.
        confirm(customer, abandoned)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("The reservation hold has expired. Please reserve again."));
        assertThat(reservationRepository.sumActiveSeatsByEventId(eventId, Instant.now())).isEqualTo(2);
    }

    @Test
    void confirmedReservationIsNotAffectedByItsOriginalHoldDeadline() throws Exception {
        UUID eventId = testData.publishedEvent(2);
        String id = id(reserve(customer, eventId, 2).andExpect(status().isCreated()));
        confirm(customer, id).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CONFIRMED"));

        testData.expireHold(UUID.fromString(id));
        expiryJob.expireStaleHolds();

        assertThat(reservationRepository.findById(UUID.fromString(id)).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.CONFIRMED);
        reserve(otherCustomer, eventId, 1).andExpect(status().isConflict());
    }

    @Test
    void sweeperCancelsExpiredHoldsOnceAnnouncesReleasedSeatsAndAudits() throws Exception {
        UUID eventId = testData.publishedEvent(10);
        UUID expired = UUID.fromString(id(reserve(customer, eventId, 3).andExpect(status().isCreated())));
        UUID stillHeld = UUID.fromString(id(reserve(otherCustomer, eventId, 2).andExpect(status().isCreated())));
        testData.expireHold(expired);

        expiryJob.expireStaleHolds();
        expiryJob.expireStaleHolds();

        assertThat(reservationRepository.findById(expired).orElseThrow().getStatus()).isEqualTo(ReservationStatus.CANCELLED);
        assertThat(reservationRepository.findById(stillHeld).orElseThrow().getStatus()).isEqualTo(ReservationStatus.PENDING);
        assertThat(lifecycleMessagesFor(expired.toString()))
                .filteredOn(payload -> payload.contains("\"CANCELLED\""))
                .hasSize(1);
        assertThat(auditLogRepository.findByResourceIdOrderByCreatedAtAsc(expired.toString()))
                .extracting(AuditLog::getAction, AuditLog::getActorId)
                .contains(org.assertj.core.groups.Tuple.tuple(AuditAction.RESERVATION_EXPIRED, "SYSTEM"));
    }

    @Test
    void cancellingAnAlreadyExpiredHoldDoesNotReleaseSeatsTwice() throws Exception {
        UUID id = UUID.fromString(id(reserve(customer, testData.publishedEvent(10), 4).andExpect(status().isCreated())));
        testData.expireHold(id);
        expiryJob.expireStaleHolds();

        mockMvc.perform(post("/api/reservations/{id}/cancel", id).header("Authorization", customer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        assertThat(lifecycleMessagesFor(id.toString()))
                .filteredOn(payload -> payload.contains("\"CANCELLED\""))
                .hasSize(1);
    }

    private ResultActions reserve(String token, UUID eventId, int seats) throws Exception {
        return mockMvc.perform(post("/api/events/{id}/reservations", eventId)
                .header("Authorization", token)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"seats\": " + seats + "}"));
    }

    private ResultActions confirm(String token, String reservationId) throws Exception {
        return mockMvc.perform(post("/api/reservations/{id}/confirm", reservationId).header("Authorization", token));
    }

    private List<String> lifecycleMessagesFor(String reservationId) {
        return outboxEventRepository.findByTopicOrderByCreatedAtAsc(TicketingEvents.TOPIC_RESERVATION_LIFECYCLE)
                .stream()
                .map(OutboxEvent::getPayload)
                .filter(payload -> payload.contains(reservationId))
                .toList();
    }

    private JsonNode json(ResultActions result) throws Exception {
        return objectMapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private String id(ResultActions result) throws Exception {
        return json(result).get("id").asString();
    }
}
