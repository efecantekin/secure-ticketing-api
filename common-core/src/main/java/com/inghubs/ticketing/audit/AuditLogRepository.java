package com.inghubs.ticketing.audit;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface AuditLogRepository extends JpaRepository<AuditLog, UUID> {

    List<AuditLog> findByResourceIdOrderByCreatedAtAsc(String resourceId);

    List<AuditLog> findByActionOrderByCreatedAtAsc(AuditAction action);
}
