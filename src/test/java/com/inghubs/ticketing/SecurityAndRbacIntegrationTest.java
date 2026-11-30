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

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class SecurityAndRbacIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    private String loginAndGetAccessToken(String email, String password) throws Exception {
        String body = """
                {"email": "%s", "password": "%s"}
                """.formatted(email, password);

        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        return json.get("accessToken").asString();
    }

    @Test
    void shouldAllowPublicDiscoveryWithoutToken() throws Exception {
        mockMvc.perform(get("/api/events/public"))
                .andExpect(status().isOk());
    }

    @Test
    void shouldForbidCustomerFromCreatingEvent() throws Exception {
        String customerToken = loginAndGetAccessToken("customer@inghubs.com", "Customer123!");
        String eventJson = """
                {
                  "title": "Unauthorized Event",
                  "venue": "Istanbul",
                  "startsAt": "%s",
                  "endsAt": "%s",
                  "capacity": 50
                }
                """.formatted(Instant.now().plus(2, ChronoUnit.DAYS), Instant.now().plus(3, ChronoUnit.DAYS));

        mockMvc.perform(post("/api/events")
                        .header("Authorization", "Bearer " + customerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(eventJson))
                .andExpect(status().isForbidden());
    }

    @Test
    void shouldEnforceOwnershipOnEventPublish() throws Exception {
        String organizerToken = loginAndGetAccessToken("organizer@inghubs.com", "Organizer123!");

        // Başka bir organizer kaydet
        String otherOrgRes = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "other-org@inghubs.com", "password": "Password123!", "role": "ORGANIZER"}
                                """))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String otherOrganizerToken = objectMapper.readTree(otherOrgRes).get("accessToken").asString();

        // İlk organizer etkinlik oluşturur
        String eventJson = """
                {
                  "title": "Tech Meetup",
                  "venue": "Vadistanbul",
                  "startsAt": "%s",
                  "endsAt": "%s",
                  "capacity": 20
                }
                """.formatted(Instant.now().plus(5, ChronoUnit.DAYS), Instant.now().plus(6, ChronoUnit.DAYS));

        String createdEvent = mockMvc.perform(post("/api/events")
                        .header("Authorization", "Bearer " + organizerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(eventJson))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        String eventId = objectMapper.readTree(createdEvent).get("id").asString();

        // İkinci organizer başkasının etkinliğini yayınlayamaz -> 403 Forbidden
        mockMvc.perform(post("/api/events/" + eventId + "/publish")
                        .header("Authorization", "Bearer " + otherOrganizerToken))
                .andExpect(status().isForbidden());

        // Asıl sahibi yayınlayabilir -> 200 OK
        mockMvc.perform(post("/api/events/" + eventId + "/publish")
                        .header("Authorization", "Bearer " + organizerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.published").value(true));
    }
}