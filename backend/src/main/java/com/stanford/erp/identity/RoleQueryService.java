package com.stanford.erp.identity;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RoleQueryService {

    public record RoleView(UUID id, String name, String description, boolean system) {}

    private final JdbcTemplate jdbc;

    public RoleQueryService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The explicit tenant filter is belt and braces; RLS enforces isolation even if it were forgotten. */
    @Transactional(readOnly = true)
    public List<RoleView> list(UUID tenantId) {
        return jdbc.query("""
                select id, name, description, is_system
                from identity.roles where tenant_id = ? order by name
                """, (rs, i) -> new RoleView(
                rs.getObject("id", UUID.class),
                rs.getString("name"),
                rs.getString("description"),
                rs.getBoolean("is_system")), tenantId);
    }
}