package com.clinova.billing;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.UUID;
import org.hibernate.Session;
import org.springframework.stereotype.Service;

/**
 * Gap-free sequential invoice numbering (ADR-0017). A per-{@code (tenant, facility_gstin,
 * financial_year)} counter, incremented via an atomic {@code INSERT … ON CONFLICT DO UPDATE … RETURNING}
 * — a row-locked increment that runs inside the caller's (issue) transaction. On rollback the increment
 * is undone (the number is reused → no gap); concurrent issues serialise on the conflicting row's lock
 * (→ no duplicate). Deliberately NOT a Postgres {@code SEQUENCE}, whose {@code nextval()} burns a number
 * on rollback and creates a permanent gap — a real GST compliance violation.
 *
 * <p>Runs on the Hibernate session's tenant-bound connection (RLS GUC set), so the counter is itself
 * tenant-isolated.
 */
@Service
public class InvoiceNumberService {

    private static final String NEXT_NUMBER = """
            INSERT INTO invoice_number_counter (id, tenant_id, facility_gstin, financial_year, last_number)
            VALUES (?, ?, ?, ?, 1)
            ON CONFLICT (tenant_id, facility_gstin, financial_year)
            DO UPDATE SET last_number = invoice_number_counter.last_number + 1
            RETURNING last_number
            """;

    @PersistenceContext
    private EntityManager entityManager;

    /** The next gap-free number for the given supplier + financial year. Must run within a transaction. */
    public long nextNumber(UUID tenantId, String facilityGstin, String financialYear) {
        return entityManager.unwrap(Session.class).doReturningWork(connection -> {
            try (PreparedStatement ps = connection.prepareStatement(NEXT_NUMBER)) {
                ps.setObject(1, UUID.randomUUID());
                ps.setObject(2, tenantId);
                ps.setString(3, facilityGstin);
                ps.setString(4, financialYear);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        });
    }
}
