package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.UserDisciplineState;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface UserDisciplineStateRepository extends JpaRepository<UserDisciplineState, UserDisciplineState.Pk> {

    Optional<UserDisciplineState> findByUserIdAndScale(UUID userId, String scale);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM UserDisciplineState s WHERE s.userId = :userId AND s.scale = :scale")
    Optional<UserDisciplineState> findByUserIdAndScaleForUpdate(@Param("userId") UUID userId,
                                                                @Param("scale") String scale);
}
