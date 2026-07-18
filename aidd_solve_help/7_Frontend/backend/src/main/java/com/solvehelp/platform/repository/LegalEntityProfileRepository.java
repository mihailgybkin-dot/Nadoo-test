package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.LegalEntityProfile;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface LegalEntityProfileRepository extends JpaRepository<LegalEntityProfile, UUID> {
}
