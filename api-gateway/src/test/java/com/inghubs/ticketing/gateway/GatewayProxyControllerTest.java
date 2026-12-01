package com.inghubs.ticketing.gateway;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.client.ResourceAccessException;

import static org.assertj.core.api.Assertions.assertThat;

class GatewayProxyControllerTest {

    private final GatewayProxyController controller = new GatewayProxyController(new ServiceRoutes(
            new ServiceRoutes.Target("http://auth"),
            new ServiceRoutes.Target("http://event"),
            new ServiceRoutes.Target("http://reservation")));

    @ParameterizedTest
    @CsvSource({
            "/api/auth/login,                                          http://auth",
            "/api/auth/refresh,                                        http://auth",
            "/api/events,                                              http://event",
            "/api/events/public,                                       http://event",
            "/api/events/0b6f5a3e-0000-0000-0000-000000000000/publish, http://event",
            "/api/events/0b6f5a3e-0000-0000-0000-000000000000/reservations, http://reservation",
            "/api/reservations/0b6f5a3e-0000-0000-0000-000000000000/cancel, http://reservation"
    })
    void routesEachPathToItsOwningService(String path, String expectedTarget) {
        assertThat(controller.resolveTargetService(path)).isEqualTo(expectedTarget);
    }

    @Test
    void unavailableDownstreamServiceAnswers503() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/events");

        var response = controller.handleDownstreamUnavailable(new ResourceAccessException("refused"), request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody()).containsEntry("status", 503).containsEntry("path", "/api/events");
    }
}
