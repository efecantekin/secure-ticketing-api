package com.inghubs.ticketing.gateway;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.client.ResourceAccessException;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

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

    /** The socket accepts connections but never answers, like a hanging service. */
    @Test
    void hangingDownstreamServiceIsAbandonedAfterTheReadTimeout() throws Exception {
        try (ServerSocket hanging = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            ServiceRoutes.Target target = new ServiceRoutes.Target(
                    "http://" + hanging.getInetAddress().getHostAddress() + ":" + hanging.getLocalPort());
            GatewayProxyController impatient = new GatewayProxyController(
                    new ServiceRoutes(target, target, target), Duration.ofSeconds(1), Duration.ofMillis(200));
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/events");

            assertTimeoutPreemptively(Duration.ofSeconds(5), () ->
                    assertThatThrownBy(() -> impatient.proxyRequest(request, null))
                            .isInstanceOf(ResourceAccessException.class));
        }
    }
}
