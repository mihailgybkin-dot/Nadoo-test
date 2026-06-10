package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.RegistrationCode;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface RegistrationCodeRepository extends JpaRepository<RegistrationCode, String> {
}
