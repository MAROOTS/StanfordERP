package com.stanford.erp.platform.audit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stanford.erp.platform.tenancy.ContextHolder;
import com.stanford.erp.platform.tenancy.RequestContext;
import com.stanford.erp.platform.web.RequestIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@Service
public class AuditService {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public AuditService(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    /** Either side may be null (created: no "before"). Never put secrets or full personal data in here. */
    public static Map<String, Object> summary(Object before, Object after) {
        Map<String, Object> s = new LinkedHashMap<>();
        if (before != null) s.put("before", before);
        if (after != null) s.put("after", after);
        return s;
    }

    /**
     * MANDATORY: must be called inside the business transaction, so the audit row commits or
     * rolls back together with the change it describes.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(String action, String entityType, UUID entityId, UUID companyId, Map<String, Object> summary) {
        RequestContext ctx = ContextHolder.requireTenant();

        String source = "SYSTEM";
        String ip = null;
        String userAgent = null;
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            HttpServletRequest req = attrs.getRequest();
            source = "API";
            ip = req.getRemoteAddr();
            userAgent = req.getHeader("User-Agent");
            if (userAgent != null && userAgent.length() > 500) {
                userAgent = userAgent.substring(0, 500);
            }
        }

        jdbc.update("""
                insert into platform.audit_events
                  (tenant_id, actor_user_id, actor_membership_id, action, entity_type, entity_id, company_id,
                   summary, request_id, source, ip_address, user_agent)
                values (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?)
                """,
                ctx.tenantId(), ctx.userId(), ctx.membershipId(), action, entityType, entityId, companyId,
                toJson(summary), MDC.get(RequestIdFilter.MDC_KEY), source, ip, userAgent);
    }

    /** Convenience for flat detail maps: details("email", e, "roles", r). */
    public static Map<String, Object> details(Object... keyValues) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            m.put((String) keyValues[i], keyValues[i + 1]);
        }
        return m;
    }

    private String toJson(Map<String, Object> summary) {
        try {
            return mapper.writeValueAsString(summary == null ? Map.of() : summary);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialise audit summary", e);
        }
    }
}