package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.ParentLinkInvite;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface ParentLinkInviteRepository extends JpaRepository<ParentLinkInvite, UUID> {

    Optional<ParentLinkInvite> findByParentIdAndChildIdAndStatus(UUID parentId, UUID childId, String status);

    List<ParentLinkInvite> findByParentIdAndStatusOrderByCreatedAtDesc(UUID parentId, String status);

    List<ParentLinkInvite> findByChildIdAndStatusOrderByCreatedAtDesc(UUID childId, String status);
}
