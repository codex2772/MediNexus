package com.clinova.scheduling;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ScheduleProviderRepository extends JpaRepository<ScheduleProvider, UUID> {
}
