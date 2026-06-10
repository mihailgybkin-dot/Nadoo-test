package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.NadoMarketItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
public interface NadoMarketItemRepository extends JpaRepository<NadoMarketItem, UUID> {
}
