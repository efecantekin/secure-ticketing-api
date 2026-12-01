package com.inghubs.ticketing.reservation;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Verifies the published contract and writes a snapshot to target/openapi (copied to docs/openapi). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class OpenApiSpecTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void documentsReservationEndpointsIncludingIdempotencyHeader() throws Exception {
        String spec = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/events/{id}/reservations'].post.parameters[?(@.name == 'Idempotency-Key')].required")
                        .value(true))
                .andExpect(jsonPath("$.paths['/api/reservations/{id}/confirm'].post").exists())
                .andExpect(jsonPath("$.paths['/api/reservations/{id}/cancel'].post").exists())
                .andReturn().getResponse().getContentAsString();

        Path out = Path.of("target", "openapi", "reservation-service.json");
        Files.createDirectories(out.getParent());
        Files.writeString(out, spec);
    }
}
