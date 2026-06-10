package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.UserMascotProgress;
import com.solvehelp.platform.domain.UserMascotProgressPk;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface UserMascotProgressRepository extends JpaRepository<UserMascotProgress, UserMascotProgressPk> {

    Optional<UserMascotProgress> findByUserIdAndMascot(UUID userId, String mascot);
}

