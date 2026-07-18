package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.PushDeviceToken;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PushDeviceTokenRepository extends JpaRepository<PushDeviceToken, UUID> {

    Optional<PushDeviceToken> findByUserIdAndPlatformAndToken(UUID userId, String platform, String token);

    List<PushDeviceToken> findByUserId(UUID userId);

    void deleteByUserId(UUID userId);
}
