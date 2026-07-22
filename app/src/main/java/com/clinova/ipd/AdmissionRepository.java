package com.clinova.ipd;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AdmissionRepository extends JpaRepository<Admission, UUID> {
}
