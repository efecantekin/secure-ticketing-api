package com.inghubs.ticketing;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class EventAndReservationLifecycleTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    private String login(String email, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "%s", "password": "%s"}
                                """.formatted(email, password)))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("accessToken").asString();
    }

    @Test
    void shouldHandleFullEventAndReservationLifecycle() throws Exception {
        String organizerToken = login("organizer@inghubs.com", "Organizer123!");
        String customerToken = login("customer@inghubs.com", "Customer123!");

        Instant startsAt = Instant.now().plus(10, ChronoUnit.DAYS);
        Instant endsAt = startsAt.plus(4, ChronoUnit.HOURS);

        // 1. Etkinlik oluştur
        String createRes = mockMvc.perform(post("/api/events")
                        .header("Authorization", "Bearer " + organizerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Java 21 Deep Dive",
                                  "venue": "Istanbul Tech Hub",
                                  "startsAt": "%s",
                                  "endsAt": "%s",
                                  "capacity": 5
                                }
                                """.formatted(startsAt, endsAt)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        JsonNode createdNode = objectMapper.readTree(createRes);
        String eventId = createdNode.get("id").asString();
        String ownerId = createdNode.get("ownerId").asString();

        // 2. Yayınlanmamış etkinliğe rezervasyon yapılamamalı (409 Conflict)
        mockMvc.perform(post("/api/events/" + eventId + "/reservations")
                        .header("Authorization", "Bearer " + customerToken)
                        .header("Idempotency-Key", "unpub-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"seats\": 2}"))
                .andExpect(status().isConflict());

        // 3. Etkinliği güncelle (PUT /api/events/{id})
        mockMvc.perform(put("/api/events/" + eventId)
                        .header("Authorization", "Bearer " + organizerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Java 21 & Spring Boot 4 Workshop",
                                  "venue": "Istanbul Tech Hub",
                                  "startsAt": "%s",
                                  "endsAt": "%s",
                                  "capacity": 4
                                }
                                """.formatted(startsAt, endsAt)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Java 21 & Spring Boot 4 Workshop"))
                .andExpect(jsonPath("$.capacity").value(4));

        // 4. Etkinliği yayınla ve listeleme + public arama uçlarını doğrula
        mockMvc.perform(post("/api/events/" + eventId + "/publish")
                        .header("Authorization", "Bearer " + organizerToken))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/events")
                        .param("ownerId", ownerId)
                        .header("Authorization", "Bearer " + organizerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == '" + eventId + "')]").exists());

        mockMvc.perform(get("/api/events/public")
                        .param("q", "Spring Boot 4"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(eventId));

        // 5. Rezervasyon oluştur (3 koltuk -> kalan 1)
        String resJson = mockMvc.perform(post("/api/events/" + eventId + "/reservations")
                        .header("Authorization", "Bearer " + customerToken)
                        .header("Idempotency-Key", "res-life-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"seats\": 3}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn().getResponse().getContentAsString();

        String reservationId = objectMapper.readTree(resJson).get("id").asString();

        // 6. Kapasiteyi mevcut rezervasyonun (3) altına düşürme engeli (409 Conflict)
        mockMvc.perform(put("/api/events/" + eventId)
                        .header("Authorization", "Bearer " + organizerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Java 21 & Spring Boot 4 Workshop",
                                  "venue": "Istanbul Tech Hub",
                                  "startsAt": "%s",
                                  "endsAt": "%s",
                                  "capacity": 2
                                }
                                """.formatted(startsAt, endsAt)))
                .andExpect(status().isConflict());

        // 7. Rezervasyonu onayla (CONFIRMED)
        mockMvc.perform(post("/api/reservations/" + reservationId + "/confirm")
                        .header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"));

        // 8. Başka bir müşteri başkasının rezervasyonunu iptal edememeli (403 Forbidden)
        String secondCustomerRes = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "cust2@inghubs.com", "password": "Password123!"}
                                """))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String secondCustomerToken = objectMapper.readTree(secondCustomerRes).get("accessToken").asString();

        mockMvc.perform(post("/api/reservations/" + reservationId + "/cancel")
                        .header("Authorization", "Bearer " + secondCustomerToken))
                .andExpect(status().isForbidden());

        // 9. Sahibi rezervasyonu iptal eder (CANCELLED) -> 3 koltuk tekrar boşa çıkar
        mockMvc.perform(post("/api/reservations/" + reservationId + "/cancel")
                        .header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        // 10. İptal edilen rezervasyon tekrar onaylanamaz (400 Bad Request)
        mockMvc.perform(post("/api/reservations/" + reservationId + "/confirm")
                        .header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isBadRequest());

        // 11. Boşa çıkan koltuklar için yeni 4 koltukluk rezervasyon yapılabilmeli
        mockMvc.perform(post("/api/events/" + eventId + "/reservations")
                        .header("Authorization", "Bearer " + secondCustomerToken)
                        .header("Idempotency-Key", "res-rebook-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"seats\": 4}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.seats").value(4));
    }

    @Test
    void shouldReturnStandardProblemDetailForValidationNotFoundAndMissingHeader() throws Exception {
        String customerToken = login("customer@inghubs.com", "Customer123!");
        String organizerToken = login("organizer@inghubs.com", "Organizer123!");

        // 1. 404 Not Found (olmayan etkinlik)
        mockMvc.perform(post("/api/events/" + UUID.randomUUID() + "/reservations")
                        .header("Authorization", "Bearer " + customerToken)
                        .header("Idempotency-Key", "not-found-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"seats\": 1}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.title").value("Resource Not Found"));

        // 2. 400 Bad Request - Eksik Idempotency-Key header'ı
        mockMvc.perform(post("/api/events/" + UUID.randomUUID() + "/reservations")
                        .header("Authorization", "Bearer " + customerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"seats\": 1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Invalid Request"));

        // 3. 400 Bad Request - Bean Validation hatası (boş başlık ve 0 kapasite)
        mockMvc.perform(post("/api/events")
                        .header("Authorization", "Bearer " + organizerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "",
                                  "venue": "",
                                  "startsAt": "%s",
                                  "endsAt": "%s",
                                  "capacity": 0
                                }
                                """.formatted(Instant.now().plus(2, ChronoUnit.DAYS), Instant.now().plus(3, ChronoUnit.DAYS))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Validation Failed"));
    }
}