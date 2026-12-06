package com.stanford.erp.platform.tenancy;

import jakarta.persistence.EntityManagerFactory;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Copies the request context into PostgreSQL right after each transaction begins.
 * set_config(..., true) is transaction-local: it disappears at COMMIT/ROLLBACK, so a pooled
 * connection can never carry one request's tenant into another.
 *
 * Only a NEW transaction applies context. Never change the context inside an open transaction.
 */
public class TenantAwareTransactionManager extends JpaTransactionManager {

    private static final String APPLY_SQL =
            "select set_config('app.user_id', ?, true), set_config('app.tenant_id', ?, true)";

    public TenantAwareTransactionManager(EntityManagerFactory emf) {
        super(emf);
    }

    @Override
    protected void doBegin(Object transaction, TransactionDefinition definition) {
        super.doBegin(transaction, definition);
        RequestContext ctx = ContextHolder.get();
        if (ctx == null) {
            return; // no context: RLS denies every tenant-scoped row
        }
        try {
            apply(ctx);
        } catch (RuntimeException | SQLException e) {
            doCleanupAfterCompletion(transaction);
            throw new CannotCreateTransactionException("Could not apply tenant context to the transaction", e);
        }
    }

    private void apply(RequestContext ctx) throws SQLException {
        DataSource ds = getDataSource();
        ConnectionHolder holder = ds == null
                ? null
                : (ConnectionHolder) TransactionSynchronizationManager.getResource(ds);
        if (holder == null) {
            throw new IllegalStateException("No JDBC connection is bound to the transaction");
        }
        Connection connection = holder.getConnection();
        try (PreparedStatement ps = connection.prepareStatement(APPLY_SQL)) {
            ps.setString(1, ctx.userId() == null ? "" : ctx.userId().toString());
            ps.setString(2, ctx.tenantId() == null ? "" : ctx.tenantId().toString());
            ps.execute();
        }
    }
}