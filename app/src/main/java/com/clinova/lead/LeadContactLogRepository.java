package com.clinova.lead;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LeadContactLogRepository extends JpaRepository<LeadContactLog, UUID> {
}
