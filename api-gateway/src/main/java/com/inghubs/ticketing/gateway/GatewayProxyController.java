package com.inghubs.ticketing.gateway;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.time.Instant;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Single entry point: routes {@code /api/**} to the owning service. Authentication is
 * enforced by each service (zero trust), so the gateway only forwards the request. It
 * replaces {@code X-Forwarded-For} with the address it sees, so a client cannot spoof the
 * IP used for rate limiting and audit logs.
 */
@RestController
public class GatewayProxyController {

    private static final Logger log = LoggerFactory.getLogger(GatewayProxyController.class);
    private static final String FORWARDED_FOR = "x-forwarded-for";
    private static final Pattern RESERVATION_CREATE_PATH = Pattern.compile("^/api/events/[^/]+/reservations/?$");
    private static final Set<String> HOP_BY_HOP_HEADERS = Set.of(
            "host", "connection", "keep-alive", "proxy-authenticate",
            "proxy-authorization", "te", "trailers", "transfer-encoding", "upgrade", "content-length"
    );

    private final RestClient restClient;
    private final String authServiceUrl;
    private final String eventServiceUrl;
    private final String reservationServiceUrl;

    public GatewayProxyController(@Value("${services.auth.url}") String authServiceUrl,
                                  @Value("${services.event.url}") String eventServiceUrl,
                                  @Value("${services.reservation.url}") String reservationServiceUrl) {
        this.restClient = RestClient.create();
        this.authServiceUrl = authServiceUrl;
        this.eventServiceUrl = eventServiceUrl;
        this.reservationServiceUrl = reservationServiceUrl;
    }

    @RequestMapping("/api/**")
    public ResponseEntity<byte[]> proxyRequest(HttpServletRequest request,
                                               @RequestBody(required = false) byte[] body) {
        String path = request.getRequestURI();
        String query = request.getQueryString();
        URI targetUri = URI.create(resolveTargetService(path) + path + (query != null ? "?" + query : ""));

        RestClient.RequestBodySpec spec = restClient.method(HttpMethod.valueOf(request.getMethod())).uri(targetUri);

        Collections.list(request.getHeaderNames()).forEach(headerName -> {
            String normalized = headerName.toLowerCase(Locale.ROOT);
            if (!HOP_BY_HOP_HEADERS.contains(normalized) && !FORWARDED_FOR.equals(normalized)) {
                Collections.list(request.getHeaders(headerName)).forEach(val -> spec.header(headerName, val));
            }
        });
        spec.header("X-Forwarded-For", request.getRemoteAddr());

        if (body != null && body.length > 0) {
            spec.body(body);
        }

        return spec.exchange((req, res) -> {
            HttpHeaders responseHeaders = new HttpHeaders();
            res.getHeaders().forEach((k, v) -> {
                if (!HOP_BY_HOP_HEADERS.contains(k.toLowerCase(Locale.ROOT))) {
                    responseHeaders.addAll(k, v);
                }
            });
            return ResponseEntity.status(res.getStatusCode())
                    .headers(responseHeaders)
                    .body(res.getBody().readAllBytes());
        });
    }

    @ExceptionHandler(ResourceAccessException.class)
    public ResponseEntity<Map<String, Object>> handleDownstreamUnavailable(ResourceAccessException ex,
                                                                           HttpServletRequest request) {
        log.warn("Downstream service unavailable for {}: {}", request.getRequestURI(), ex.getMessage());
        HttpStatus status = HttpStatus.SERVICE_UNAVAILABLE;
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of(
                        "timestamp", Instant.now().toString(),
                        "status", status.value(),
                        "error", status.getReasonPhrase(),
                        "message", "Downstream service is unavailable. Please retry later.",
                        "path", request.getRequestURI()));
    }

    String resolveTargetService(String path) {
        if (path.startsWith("/api/auth")) {
            return authServiceUrl;
        }
        if (path.startsWith("/api/reservations") || RESERVATION_CREATE_PATH.matcher(path).matches()) {
            return reservationServiceUrl;
        }
        return eventServiceUrl;
    }
}
