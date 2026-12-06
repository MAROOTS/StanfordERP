package com.stanford.erp.platform.audit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stanford.erp.platform.security.PermissionChecker;
import com.stanford.erp.platform.tenancy.ContextHolder;
import com.stanford.erp.platform.tenancy.RequestContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuditQueryService {

    public static final String AUDIT_READ = "platform.audit.read";
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_PAGE = 100_000;

    public record AuditEventView(UUID id, Instant createdAt, String action, String entityType, UUID entityId,
                                 UUID companyId, JsonNode summary, String requestId, String source,
                                 UUID actorId, String actorEmail, String actorName) {}

    public record AuditPage(List<AuditEventView> items, int page, int size, boolean hasMore) {}

    private static final String SQL = """
            select e.id, e.created_at, e.action, e.entity_type, e.entity_id, e.company_id,
                   e.summary::text as summary, e.request_id, e.source,
                   u.id as actor_id, u.email as actor_email, u.display_name as actor_name
            from platform.audit_events e
            left join identity.users u on u.id = e.actor_user_id
            where e.tenant_id = ?
              and (?::text is null or e.entity_type = ?)
            order by e.created_at desc, e.id desc
            limit ? offset ?
            """;

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final PermissionChecker permissions;

    public AuditQueryService(JdbcTemplate jdbc, ObjectMapper mapper, PermissionChecker permissions) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.permissions = permissions;
    }

    @Transactional(readOnly = true)
    public AuditPage list(String entityType, int page, int size) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(AUDIT_READ);

        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        int safePage = Math.min(Math.max(page, 0), MAX_PAGE);
        String filter = entityType == null || entityType.isBlank() ? null : entityType.trim();

        List<AuditEventView> rows = jdbc.query(SQL, this::map,
                ctx.tenantId(), filter, filter, safeSize + 1, (long) safePage * safeSize);
        boolean hasMore = rows.size() > safeSize;
        return new AuditPage(hasMore ? List.copyOf(rows.subList(0, safeSize)) : rows, safePage, safeSize, hasMore);
    }

    private AuditEventView map(ResultSet rs, int row) throws SQLException {
        try {
            OffsetDateTime created = rs.getObject("created_at", OffsetDateTime.class);
            return new AuditEventView(
                    rs.getObject("id", UUID.class),
                    created.toInstant(),
                    rs.getString("action"),
                    rs.getString("entity_type"),
                    rs.getObject("entity_id", UUID.class),
                    rs.getObject("company_id", UUID.class),
                    mapper.readTree(rs.getString("summary")),
                    rs.getString("request_id"),
                    rs.getString("source"),
                    rs.getObject("actor_id", UUID.class),
                    rs.getString("actor_email"),
                    rs.getString("actor_name"));
        } catch (JsonProcessingException e) {
            throw new SQLException("Corrupt audit summary", e);
        }
    }
}