package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.ChildTask;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface ChildTaskRepository extends JpaRepository<ChildTask, UUID> {
    List<ChildTask> findByParentIdOrChildId(UUID parentId, UUID childId);

    Optional<ChildTask> findByDealId(UUID dealId);
}
