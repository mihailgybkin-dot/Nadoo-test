package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.OfferText;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface OfferTextRepository extends JpaRepository<OfferText, String> {
}
