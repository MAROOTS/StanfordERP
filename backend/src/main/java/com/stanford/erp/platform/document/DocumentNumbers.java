package com.stanford.erp.platform.document;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Legal document numbers without gaps or duplicates: one counter per company, document type and calendar year. */
@Repository
public class DocumentNumbers {

    private final JdbcTemplate jdbc;

    public DocumentNumbers(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Holds the counter row until commit: numbers are handed out one at a time, and a rollback gives the number back. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String next(UUID tenantId, UUID companyId, String documentType, int period) {
        Long next = jdbc.queryForObject("""
                insert into platform.document_numbers (tenant_id, company_id, document_type, period, last_number)
                values (?, ?, ?, ?, 1)
                on conflict (tenant_id, company_id, document_type, period)
                do update set last_number = document_numbers.last_number + 1
                returning last_number
                """, Long.class, tenantId, companyId, documentType, period);
        return "%s-%d-%05d".formatted(documentType, period, next);
    }
}
