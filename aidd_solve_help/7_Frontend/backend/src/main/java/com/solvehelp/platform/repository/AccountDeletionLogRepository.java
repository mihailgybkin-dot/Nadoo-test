package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.AccountDeletionLog;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface AccountDeletionLogRepository extends JpaRepository<AccountDeletionLog, UUID> {
}
