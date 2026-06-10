package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.User;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface UserRepository extends JpaRepository<User, UUID> {

    Optional<User> findByPhone(String phone);
    Optional<User> findByEmail(String email);
    boolean existsByPhone(String phone);
    java.util.List<User> findByParentId(UUID parentId);

    Optional<User> findByChildPublicId(String childPublicId);

    long countByRegisteredAtGreaterThanEqual(Instant from);

    @Query("SELECT u FROM User u WHERE "
            + "(:q IS NULL OR :q = '' OR "
            + "LOWER(COALESCE(u.phone, '')) LIKE LOWER(CONCAT('%', :q, '%')) OR "
            + "LOWER(COALESCE(u.firstName, '')) LIKE LOWER(CONCAT('%', :q, '%')) OR "
            + "LOWER(COALESCE(u.lastName, '')) LIKE LOWER(CONCAT('%', :q, '%')) OR "
            + "LOWER(COALESCE(u.email, '')) LIKE LOWER(CONCAT('%', :q, '%'))) "
            + "ORDER BY u.registeredAt DESC")
    Page<User> search(@Param("q") String q, Pageable pageable);
}
