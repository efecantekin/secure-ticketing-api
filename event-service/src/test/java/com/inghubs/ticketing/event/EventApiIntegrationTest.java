package com.inghubs.ticketing.event;

import com.inghubs.ticketing.audit.AuditAction;
import com.inghubs.ticketing.audit.AuditLog;
import com.inghubs.ticketing.audit.AuditLogRepository;
import com.inghubs.ticketing.events.TicketingEvents;
import com.inghubs.ticketing.outbox.OutboxEvent;
import com.inghubs.ticketing.outbox.OutboxEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Event management through the real security chain (JWT filter + method security) on H2.
 * Covers role rules, ownership rules, visibility of drafts and the outbox/audit side effects.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class EventApiIntegrationTest {

    private static final Instant STARTS_AT = Instant.now().plus(30, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private EventSeatProjectionRepository seatProjectionRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    private final UUID organizerId = UUID.randomUUID();
    private final UUID otherOrganizerId = UUID.randomUUID();
    private final UUID adminId = UUID.randomUUID();
    private final UUID customerId = UUID.randomUUID();

    private String organizer;
    private String otherOrganizer;
    private String admin;
    private String customer;

    @BeforeEach
    void setUp() {
        organizer = TestTokens.bearer(organizerId, "ORGANIZER");
        otherOrganizer = TestTokens.bearer(otherOrganizerId, "ORGANIZER");
        admin = TestTokens.bearer(adminId, "ADMIN");
        customer = TestTokens.bearer(customerId, "CUSTOMER");
    }

    // ---- Authentication ----------------------------------------------------------------

    @Test
    void protectedEndpointsRequireToken() throws Exception {
        mockMvc.perform(get("/api/events"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
        mockMvc.perform(post("/api/events").contentType(MediaType.APPLICATION_JSON).content(eventJson("x", 10)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void refreshTokenIsNotAcceptedAsAccessToken() throws Exception {
        mockMvc.perform(get("/api/events").header("Authorization", TestTokens.bearerRefreshToken(adminId, "ADMIN")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void expiredTokenIsRejected() throws Exception {
        mockMvc.perform(get("/api/events").header("Authorization", TestTokens.bearerExpired(adminId, "ADMIN")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void forgedSignatureIsRejected() throws Exception {
        String token = organizer.substring(0, organizer.length() - 4) + "AAAA";
        mockMvc.perform(get("/api/events").header("Authorization", token))
                .andExpect(status().isUnauthorized());
    }

    // ---- Create ------------------------------------------------------------------------

    @Test
    void organizerCreatesDraftEventOwnedByThem() throws Exception {
        String id = createEvent(organizer, "Spring Summit", 100)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ownerId").value(organizerId.toString()))
                .andExpect(jsonPath("$.published").value(false))
                .andExpect(jsonPath("$.availableSeats").value(100))
                .andReturn().getResponse().getContentAsString().transform(this::idOf);

        UUID eventId = UUID.fromString(id);
        assertThat(outboxEventRepository.findByTopicOrderByCreatedAtAsc(TicketingEvents.TOPIC_EVENT_LIFECYCLE))
                .extracting(OutboxEvent::getMessageKey).contains(id);
        assertThat(auditLogRepository.findByResourceIdOrderByCreatedAtAsc(id))
                .extracting(AuditLog::getAction, AuditLog::getActorId)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(AuditAction.EVENT_CREATED, organizerId.toString()));
        assertThat(eventRepository.findById(eventId)).isPresent();
    }

    @Test
    void adminCanCreateEvents() throws Exception {
        createEvent(admin, "Admin Event", 10).andExpect(status().isCreated());
    }

    @Test
    void customerCannotCreateEvents() throws Exception {
        createEvent(customer, "Nope", 10)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403));
    }

    @Test
    void invalidEventIsRejectedWithFieldErrors() throws Exception {
        mockMvc.perform(post("/api/events")
                        .header("Authorization", organizer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title": "", "venue": "Hall", "startsAt": "%s", "endsAt": "%s", "capacity": 0}
                                """.formatted(STARTS_AT, STARTS_AT.plusSeconds(3600))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.validationErrors.title").exists())
                .andExpect(jsonPath("$.validationErrors.capacity").exists());
    }

    @Test
    void endBeforeStartIsRejected() throws Exception {
        mockMvc.perform(post("/api/events")
                        .header("Authorization", organizer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title": "Backwards", "venue": "Hall", "startsAt": "%s", "endsAt": "%s", "capacity": 5}
                                """.formatted(STARTS_AT, STARTS_AT.minusSeconds(3600))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Event end time must be after start time."));
    }

    // ---- Update ------------------------------------------------------------------------

    @Test
    void ownerCanUpdateTheirEvent() throws Exception {
        String id = createdEventId(organizer, "Before", 50);

        updateEvent(organizer, id, "After", 60)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("After"))
                .andExpect(jsonPath("$.capacity").value(60))
                .andExpect(jsonPath("$.version").value(1));
    }

    @Test
    void otherOrganizerCannotUpdateSomeoneElsesEvent() throws Exception {
        String id = createdEventId(organizer, "Mine", 50);

        updateEvent(otherOrganizer, id, "Hijacked", 50).andExpect(status().isForbidden());
        assertThat(eventRepository.findById(UUID.fromString(id)).orElseThrow().getTitle()).isEqualTo("Mine");
    }

    @Test
    void customerCannotUpdateEvenWithMatchingId() throws Exception {
        String id = createdEventId(organizer, "Mine", 50);
        String customerWithOrganizerId = TestTokens.bearer(organizerId, "CUSTOMER");

        updateEvent(customerWithOrganizerId, id, "Hijacked", 50).andExpect(status().isForbidden());
    }

    @Test
    void adminCanUpdateAnyEvent() throws Exception {
        String id = createdEventId(organizer, "Mine", 50);

        updateEvent(admin, id, "Moderated", 50).andExpect(status().isOk());
    }

    @Test
    void updatingUnknownEventReturns404() throws Exception {
        updateEvent(organizer, UUID.randomUUID().toString(), "Ghost", 10).andExpect(status().isNotFound());
    }

    @Test
    void capacityCannotDropBelowReservedSeats() throws Exception {
        String id = createdEventId(organizer, "Popular", 50);
        seatProjectionRepository.save(new EventSeatProjection(UUID.fromString(id), 40));

        updateEvent(organizer, id, "Popular", 30)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Capacity (30) cannot be less than already reserved seats (40)."));
    }

    // ---- Publish -----------------------------------------------------------------------

    @Test
    void ownerPublishesDraftOnlyOnce() throws Exception {
        String id = createdEventId(organizer, "Launch", 20);

        publish(organizer, id).andExpect(status().isOk()).andExpect(jsonPath("$.published").value(true));
        publish(organizer, id).andExpect(status().isConflict());

        assertThat(auditLogRepository.findByResourceIdOrderByCreatedAtAsc(id))
                .extracting(AuditLog::getAction)
                .containsExactly(AuditAction.EVENT_CREATED, AuditAction.EVENT_PUBLISHED);
    }

    @Test
    void nonOwnerCannotPublish() throws Exception {
        String id = createdEventId(organizer, "Launch", 20);

        publish(otherOrganizer, id).andExpect(status().isForbidden());
        publish(customer, id).andExpect(status().isForbidden());
    }

    // ---- Listing and discovery ------------------------------------------------------------

    @Test
    void draftsAreVisibleOnlyToOwnerAndAdmin() throws Exception {
        String draftId = createdEventId(organizer, "Secret Draft", 10);

        mockMvc.perform(get("/api/events").header("Authorization", customer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", not(hasItem(draftId))));
        mockMvc.perform(get("/api/events").header("Authorization", otherOrganizer))
                .andExpect(jsonPath("$[*].id", not(hasItem(draftId))));
        mockMvc.perform(get("/api/events").header("Authorization", organizer))
                .andExpect(jsonPath("$[*].id", hasItem(draftId)));
        mockMvc.perform(get("/api/events").header("Authorization", admin))
                .andExpect(jsonPath("$[*].id", hasItem(draftId)));
    }

    @Test
    void listCanBeFilteredByOwner() throws Exception {
        String mine = createdEventId(organizer, "Mine", 10);
        String theirs = createdEventId(otherOrganizer, "Theirs", 10);

        mockMvc.perform(get("/api/events").param("ownerId", organizerId.toString()).header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", hasItem(mine)))
                .andExpect(jsonPath("$[*].id", not(hasItem(theirs))))
                .andExpect(jsonPath("$[*].ownerId", not(hasItem(otherOrganizerId.toString()))));
    }

    @Test
    void publicDiscoveryNeedsNoTokenAndReturnsOnlyPublishedEvents() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        String published = createdEventId(organizer, "Jazz Night " + tag, 10);
        publish(organizer, published).andExpect(status().isOk());
        String draft = createdEventId(organizer, "Jazz Draft " + tag, 10);

        mockMvc.perform(get("/api/events/public").param("q", tag.toUpperCase()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", hasItem(published)))
                .andExpect(jsonPath("$[*].id", not(hasItem(draft))));
    }

    @Test
    void publicDiscoveryFiltersByDateRange() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        String id = createdEventId(organizer, "Dated " + tag, 10);
        publish(organizer, id).andExpect(status().isOk());

        mockMvc.perform(get("/api/events/public").param("q", tag)
                        .param("from", STARTS_AT.minus(1, ChronoUnit.DAYS).toString())
                        .param("to", STARTS_AT.plus(1, ChronoUnit.DAYS).toString()))
                .andExpect(jsonPath("$[*].id", hasItem(id)));
        mockMvc.perform(get("/api/events/public").param("q", tag)
                        .param("from", STARTS_AT.plus(1, ChronoUnit.DAYS).toString()))
                .andExpect(jsonPath("$[*].id", not(hasItem(id))));
    }

    @Test
    void invalidDateParameterReturns400() throws Exception {
        mockMvc.perform(get("/api/events/public").param("from", "yesterday"))
                .andExpect(status().isBadRequest());
    }

    // ---- helpers ---------------------------------------------------------------------------

    private ResultActions createEvent(String token, String title, int capacity) throws Exception {
        return mockMvc.perform(post("/api/events")
                .header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(eventJson(title, capacity)));
    }

    private String createdEventId(String token, String title, int capacity) throws Exception {
        return idOf(createEvent(token, title, capacity)
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());
    }

    private ResultActions updateEvent(String token, String id, String title, int capacity) throws Exception {
        return mockMvc.perform(put("/api/events/{id}", id)
                .header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(eventJson(title, capacity)));
    }

    private ResultActions publish(String token, String id) throws Exception {
        return mockMvc.perform(post("/api/events/{id}/publish", id).header("Authorization", token));
    }

    private static String eventJson(String title, int capacity) {
        return """
                {"title": "%s", "venue": "Main Hall", "startsAt": "%s", "endsAt": "%s", "capacity": %d}
                """.formatted(title, STARTS_AT, STARTS_AT.plus(3, ChronoUnit.HOURS), capacity);
    }

    private String idOf(String json) {
        return objectMapper.readTree(json).get("id").asString();
    }
}
