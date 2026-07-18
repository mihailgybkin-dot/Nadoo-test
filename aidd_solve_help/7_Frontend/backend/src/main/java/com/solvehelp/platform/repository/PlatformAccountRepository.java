package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.PlatformAccount;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface PlatformAccountRepository extends JpaRepository<PlatformAccount, Integer> {

    /** Строка счёта платформы под пессимистичной блокировкой (для конкурентных начислений комиссии). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM PlatformAccount a WHERE a.id = :id")
    Optional<PlatformAccount> findByIdForUpdate(@Param("id") Integer id);
}
