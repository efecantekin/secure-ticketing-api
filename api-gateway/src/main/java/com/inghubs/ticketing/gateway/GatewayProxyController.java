package com.inghubs.ticketing.gateway;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.util.Collections;
import java.util.Set;

@RestController
public class GatewayProxyController {

    private static final Set<String> HOP_BY_HOP_HEADERS = Set.of(
            "host", "connection", "keep-alive", "proxy-authenticate",
            "proxy-authorization", "te", "trailers", "transfer-encoding", "upgrade", "content-length"
    );

    private final RestClient restClient = RestClient.create();

    @Value("${services.auth.url:http://localhost:8081}")
    private String authServiceUrl;

    @Value("${services.event.url:http://localhost:8082}")
    private String eventServiceUrl;

    @Value("${services.reservation.url:http://localhost:8083}")
    private String reservationServiceUrl;

    @RequestMapping("/api/**")
    public ResponseEntity<byte[]> proxyRequest(HttpServletRequest request,
                                               @RequestBody(required = false) byte[] body) {
        String path = request.getRequestURI();
        String targetBaseUrl = resolveTargetService(path);
        String query = request.getQueryString();
        URI targetUri = URI.create(targetBaseUrl + path + (query != null ? "?" + query : ""));

        HttpMethod method = HttpMethod.valueOf(request.getMethod());
        RestClient.RequestBodySpec spec = restClient.method(method).uri(targetUri);

        Collections.list(request.getHeaderNames()).forEach(headerName -> {
            if (!HOP_BY_HOP_HEADERS.contains(headerName.toLowerCase())) {
                Collections.list(request.getHeaders(headerName))
                        .forEach(val -> spec.header(headerName, val));
            }
        });

        if (body != null && body.length > 0) {
            spec.body(body);
        }

        return spec.exchange((req, res) -> {
            HttpHeaders responseHeaders = new HttpHeaders();
            res.getHeaders().forEach((k, v) -> {
                if (!HOP_BY_HOP_HEADERS.contains(k.toLowerCase())) {
                    responseHeaders.addAll(k, v);
                }
            });
            byte[] responseBody = res.getBody().readAllBytes();
            return ResponseEntity.status(res.getStatusCode())
                    .headers(responseHeaders)
                    .body(responseBody);
        });
    }

    private String resolveTargetService(String path) {
        if (path.startsWith("/api/auth")) {
            return authServiceUrl;
        }
        if (path.startsWith("/api/reservations") || path.matches("^/api/events/[^/]+/reservations.*")) {
            return reservationServiceUrl;
        }
        if (path.startsWith("/api/events")) {
            return eventServiceUrl;
        }
        return eventServiceUrl;
    }
}