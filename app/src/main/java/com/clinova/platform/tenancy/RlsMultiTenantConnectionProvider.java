package com.clinova.platform.tenancy;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.hibernate.engine.jdbc.connections.spi.MultiTenantConnectionProvider;
import org.springframework.stereotype.Component;

/**
 * Sets the Postgres session variable {@code app.current_tenant} on every connection Hibernate
 * hands out, so Row-Level Security policies (V1 migration) scope every query/write to the
 * current tenant (ADR-0005). The value comes from {@link ContextTenantIdentifierResolver}.
 *
 * <p>NOTE (flagged in Step 7): ADR-0005 says {@code SET LOCAL} "at the start of each transaction".
 * A {@code MultiTenantConnectionProvider} runs at connection <em>checkout</em>, which is before
 * Hibernate opens the transaction, so {@code SET LOCAL} would be a no-op there. We instead use
 * session-scoped {@code set_config(..., false)} and RESET the GUC on release, which is safe with
 * connection pooling because a returned connection is always reset before reuse.
 */
@Component
public class RlsMultiTenantConnectionProvider implements MultiTenantConnectionProvider<String> {

    private static final String SET_TENANT = "SELECT set_config('app.current_tenant', ?, false)";
    private static final String CLEAR_TENANT = "SELECT set_config('app.current_tenant', '', false)";

    private final transient DataSource dataSource;

    public RlsMultiTenantConnectionProvider(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public Connection getAnyConnection() throws SQLException {
        Connection connection = dataSource.getConnection();
        applyTenant(connection, "");
        return connection;
    }

    @Override
    public void releaseAnyConnection(Connection connection) throws SQLException {
        clearTenant(connection);
        connection.close();
    }

    @Override
    public Connection getConnection(String tenantIdentifier) throws SQLException {
        Connection connection = dataSource.getConnection();
        // "system" (no tenant) -> empty => RLS tables match nothing (fail closed); root tables still writable.
        applyTenant(connection, ContextTenantIdentifierResolver.SYSTEM.equals(tenantIdentifier) ? "" : tenantIdentifier);
        return connection;
    }

    @Override
    public void releaseConnection(String tenantIdentifier, Connection connection) throws SQLException {
        clearTenant(connection);
        connection.close();
    }

    @Override
    public boolean supportsAggressiveRelease() {
        return false;
    }

    @Override
    public boolean isUnwrappableAs(Class<?> unwrapType) {
        return false;
    }

    @Override
    public <T> T unwrap(Class<T> unwrapType) {
        return null;
    }

    private void applyTenant(Connection connection, String tenant) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(SET_TENANT)) {
            ps.setString(1, tenant);
            ps.execute();
        }
    }

    private void clearTenant(Connection connection) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(CLEAR_TENANT)) {
            ps.execute();
        }
    }
}
