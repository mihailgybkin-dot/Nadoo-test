package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.EmailRegistrationCode;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface EmailRegistrationCodeRepository extends JpaRepository<EmailRegistrationCode, String> {
}
