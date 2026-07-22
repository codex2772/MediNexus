package com.clinova.platform.tenancy;

import com.clinova.shared.TenantContext;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.UUID;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Before;
import org.hibernate.Session;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Defense-in-depth for tenant isolation (ADR-0005): enables the Hibernate {@code tenantFilter}
 * on the active session so ORM queries also carry a {@code tenant_id} predicate. RLS remains the
 * authoritative backstop at the database; this is the belt to its braces.
 *
 * <p>Targets repository calls, which always execute inside an active persistence context when
 * invoked from a {@code @Transactional} application service — so the EntityManager is guaranteed
 * bound before we unwrap it.
 */
@Aspect
@Component
public class TenantFilterAspect {

    @PersistenceContext
    private EntityManager entityManager;

    @Before("execution(* com.clinova..*Repository.*(..))")
    public void enableTenantFilter() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            return;
        }
        UUID tenant = TenantContext.getTenant();
        if (tenant == null) {
            return;
        }
        Session session = entityManager.unwrap(Session.class);
        session.enableFilter("tenantFilter").setParameter("tenantId", tenant);
    }
}
