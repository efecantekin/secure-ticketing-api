package com.inghubs.ticketing.audit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class AuditServiceTest {

    private final AuditLogRepository repository = mock(AuditLogRepository.class);
    private final AuditService auditService = new AuditService(repository);

    @AfterEach
    void resetRequestContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void capturesActorResourceIpAndUserAgentFromCurrentRequest() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Forwarded-For", "203.0.113.7");
        request.addHeader("User-Agent", "JUnit");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        UUID actor = UUID.randomUUID();
        UUID resource = UUID.randomUUID();

        auditService.record(actor, AuditAction.EVENT_CREATED, AuditResourceType.EVENT, resource);

        AuditLog saved = captureSaved();
        assertThat(saved.getActorId()).isEqualTo(actor.toString());
        assertThat(saved.getAction()).isEqualTo(AuditAction.EVENT_CREATED);
        assertThat(saved.getResourceType()).isEqualTo(AuditResourceType.EVENT);
        assertThat(saved.getResourceId()).isEqualTo(resource.toString());
        assertThat(saved.getIp()).isEqualTo("203.0.113.7");
        assertThat(saved.getUserAgent()).isEqualTo("JUnit");
        assertThat(saved.getCreatedAt()).isNotNull();
    }

    @Test
    void recordsSystemContextAndAnonymousActorOutsideHttpRequests() {
        auditService.record(null, AuditAction.LOGIN_FAILED, AuditResourceType.USER, null);

        AuditLog saved = captureSaved();
        assertThat(saved.getActorId()).isEqualTo("ANONYMOUS");
        assertThat(saved.getResourceId()).isNull();
        assertThat(saved.getIp()).isEqualTo(AuditService.SYSTEM);
        assertThat(saved.getUserAgent()).isEqualTo(AuditService.SYSTEM);
    }

    @Test
    void truncatesVeryLongUserAgents() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("User-Agent", "x".repeat(2000));
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        auditService.record("actor", AuditAction.LOGIN_SUCCEEDED, AuditResourceType.USER, "actor");

        assertThat(captureSaved().getUserAgent()).hasSize(512);
    }

    private AuditLog captureSaved() {
        ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
        verify(repository).save(captor.capture());
        return captor.getValue();
    }
}
