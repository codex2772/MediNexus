package com.clinova.spine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.clinova.AbstractPostgresIT;
import com.clinova.tenant.TenantProvisioningService;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;

/**
 * Proves the identity-resolution DB role (ADR-0013) is genuinely least-privilege — same rigor as the
 * pool-safety tests. The {@code clinova_identity} role may read the (slug -> tenant_id) directory and
 * NOTHING else: not other organization columns, not patient/app_user/audit data.
 */
class TenantIdentityRoleLeastPrivilegeTest extends AbstractPostgresIT {

    @Autowired
    private TenantProvisioningService tenants;
    @Autowired
    @Qualifier("identityDataSource")
    private DataSource identityDataSource;

    @Test
    void identity_role_can_read_only_the_slug_directory() throws SQLException {
        UUID orgId = UUID.randomUUID();
        String slug = "leastpriv-" + orgId.toString().substring(0, 8);
        tenants.createOrganization(orgId, slug, "Least-Privilege Clinic");

        // CAN resolve slug -> tenant_id via the directory view
        try (Connection c = identityDataSource.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT tenant_id FROM tenant_directory WHERE slug = ?")) {
            ps.setString(1, slug);
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getObject("tenant_id", UUID.class)).isEqualTo(orgId);
            }
        }

        // CANNOT read anything else — no grants exist for this role on any base table
        assertDenied("SELECT * FROM organization");
        assertDenied("SELECT name FROM organization");
        assertDenied("SELECT * FROM patient");
        assertDenied("SELECT * FROM app_user");
        assertDenied("SELECT * FROM audit_log");
        assertDenied("SELECT * FROM event_publication");
    }

    private void assertDenied(String sql) {
        assertThatThrownBy(() -> {
            try (Connection c = identityDataSource.getConnection();
                 PreparedStatement ps = c.prepareStatement(sql);
                 ResultSet rs = ps.executeQuery()) {
                rs.next();
            }
        })
                .as("identity role must be denied: %s", sql)
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("permission denied");
    }
}
