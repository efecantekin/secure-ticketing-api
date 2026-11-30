package com.inghubs.ticketing.audit;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuditService {

    private final AuditLogRepository auditLogRepository;

    public AuditService(AuditLogRepository auditLogRepository) {
        this.auditLogRepository = auditLogRepository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void log(String actorId, String action, String resourceType, String resourceId, String ip, String userAgent) {
        AuditLog entry = new AuditLog(actorId, action, resourceType, resourceId, ip, userAgent);
        auditLogRepository.save(entry);
    }
}