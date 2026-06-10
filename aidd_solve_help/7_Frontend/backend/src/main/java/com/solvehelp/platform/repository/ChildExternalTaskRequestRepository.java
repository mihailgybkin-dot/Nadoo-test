package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.ChildExternalTaskRequest;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ChildExternalTaskRequestRepository extends JpaRepository<ChildExternalTaskRequest, UUID> {

    List<ChildExternalTaskRequest> findByParentIdAndStatusOrderByCreatedAtDesc(UUID parentId, String status);

    Optional<ChildExternalTaskRequest> findByIdAndParentId(UUID id, UUID parentId);

    Optional<ChildExternalTaskRequest> findByTaskListingIdAndChildIdAndStatus(
            UUID taskListingId, UUID childId, String status);
}
