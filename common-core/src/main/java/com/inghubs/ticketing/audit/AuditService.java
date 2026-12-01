package com.inghubs.ticketing.audit;

import com.inghubs.ticketing.common.ClientIpResolver;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Objects;

/**
 * Writes audit records. The record joins the caller's transaction, so an action that rolls
 * back leaves no audit entry, and a committed action always has one. IP and User-Agent are
 * read from the current HTTP request; outside a request (Kafka consumers, schedulers,
 * tests) they are recorded as {@code SYSTEM}.
 */
@Service
public class AuditService {

    static final String SYSTEM = "SYSTEM";
    private static final int MAX_USER_AGENT_LENGTH = 512;

    private final AuditLogRepository repository;

    public AuditService(AuditLogRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public void record(Object actorId, AuditAction action, AuditResourceType resourceType, Object resourceId) {
        HttpServletRequest request = currentRequest();
        String ip = request != null ? ClientIpResolver.resolve(request) : SYSTEM;
        String userAgent = request != null ? truncate(request.getHeader(HttpHeaders.USER_AGENT)) : SYSTEM;

        repository.save(new AuditLog(
                Objects.toString(actorId, "ANONYMOUS"),
                action,
                resourceType,
                Objects.toString(resourceId, null),
                ip,
                userAgent
        ));
    }

    private static HttpServletRequest currentRequest() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            return attributes.getRequest();
        }
        return null;
    }

    private static String truncate(String value) {
        if (value == null) {
            return null;
        }
        return value.length() > MAX_USER_AGENT_LENGTH ? value.substring(0, MAX_USER_AGENT_LENGTH) : value;
    }
}
