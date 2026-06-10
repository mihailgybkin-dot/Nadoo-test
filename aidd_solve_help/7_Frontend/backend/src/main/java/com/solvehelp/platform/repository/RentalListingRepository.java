package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.RentalListing;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Repository
public interface RentalListingRepository extends JpaRepository<RentalListing, UUID> {
    List<RentalListing> findByOwnerId(UUID ownerId);

    @Query("SELECT r FROM RentalListing r WHERE r.latitude BETWEEN :latMin AND :latMax AND r.longitude BETWEEN :lonMin AND :lonMax "
            + "AND r.listingStatus = 'open'")
    List<RentalListing> findByBbox(@Param("latMin") BigDecimal latMin, @Param("latMax") BigDecimal latMax,
                                    @Param("lonMin") BigDecimal lonMin, @Param("lonMax") BigDecimal lonMax);
}
