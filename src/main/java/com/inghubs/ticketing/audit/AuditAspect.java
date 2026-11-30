package com.inghubs.ticketing.audit;

import com.inghubs.ticketing.auth.UserPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.lang.reflect.Method;

@Aspect
@Component
public class AuditAspect {

    private final AuditService auditService;

    public AuditAspect(AuditService auditService) {
        this.auditService = auditService;
    }

    @Around("@annotation(auditable)")
    public Object auditMethod(ProceedingJoinPoint joinPoint, Auditable auditable) throws Throwable {
        String actorId = resolveActorId();
        String ip = resolveClientIp();
        String userAgent = resolveUserAgent();

        try {
            Object result = joinPoint.proceed();
            String resourceId = extractResourceId(result, joinPoint.getArgs());
            auditService.log(actorId, auditable.action(), auditable.resourceType(), resourceId, ip, userAgent);
            return result;
        } catch (Throwable ex) {
            String resourceId = extractResourceId(null, joinPoint.getArgs());
            auditService.log(actorId, auditable.action() + "_FAILED", auditable.resourceType(), resourceId, ip, userAgent);
            throw ex;
        }
    }

    private String resolveActorId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof UserPrincipal principal) {
            return principal.id().toString();
        }
        return "ANONYMOUS";
    }

    private String resolveClientIp() {
        ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attrs == null) return "SYSTEM";
        HttpServletRequest req = attrs.getRequest();
        String forwarded = req.getHeader("X-Forwarded-For");
        return (forwarded != null && !forwarded.isBlank()) ? forwarded.split(",")[0].trim() : req.getRemoteAddr();
    }

    private String resolveUserAgent() {
        ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attrs == null) return "SYSTEM";
        String ua = attrs.getRequest().getHeader("User-Agent");
        return ua != null ? ua.substring(0, Math.min(ua.length(), 500)) : "UNKNOWN";
    }

    private String extractResourceId(Object result, Object[] args) {
        if (result != null) {
            try {
                Method idMethod = result.getClass().getMethod("id");
                Object idVal = idMethod.invoke(result);
                if (idVal != null) return idVal.toString();
            } catch (Exception ignored) {}
        }
        if (args != null && args.length > 0 && args[0] != null) {
            return args[0].toString();
        }
        return null;
    }
}