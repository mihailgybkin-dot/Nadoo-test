package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.ChildTask;
import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.TaskListing;
import com.solvehelp.platform.repository.ChildTaskRepository;
import com.solvehelp.platform.repository.DealEscrowRepository;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.TaskListingRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Короткий TX: listing/deal/escrow коммитятся до Register/Debit.
 * {@code initiateDealPayment} — {@code NOT_SUPPORTED}; без коммита он не видит pending
 * и отдаёт пустой ответ («Не удалось открыть оплату гаранта»).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TaskPublishCommitter {

    private final TaskListingRepository taskListingRepository;
    private final ChildTaskRepository childTaskRepository;
    private final DealRepository dealRepository;
    private final DealEscrowRepository dealEscrowRepository;
    private final EscrowPaymentService escrowPaymentService;
    private final VerificationLevelService verificationLevelService;

    public record PendingTask(TaskListing listing, Deal deal) {}

    public record PendingFamily(ChildTask task, Deal deal) {}

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public PendingTask savePendingTask(TaskListing listing, Deal deal, UUID payerUserId,
                                       BigDecimal charge, BigDecimal reward) {
        TaskListing savedListing = taskListingRepository.save(listing);
        deal.setTaskListingId(savedListing.getId());
        Deal savedDeal = dealRepository.save(deal);
        escrowPaymentService.registerPendingEscrow(
                savedDeal.getId(), payerUserId, payerUserId, charge,
                BigDecimal.ZERO, reward, BigDecimal.ZERO);
        return new PendingTask(savedListing, savedDeal);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void rollbackTask(UUID listingId, UUID dealId) {
        if (dealId != null) {
            dealEscrowRepository.findByDealId(dealId).ifPresent(dealEscrowRepository::delete);
            dealRepository.findById(dealId).ifPresent(d -> {
                log.info("Task publish rollback delete deal {}", dealId);
                dealRepository.delete(d);
            });
        }
        if (listingId != null) {
            taskListingRepository.findById(listingId).ifPresent(t -> {
                log.info("Task publish rollback delete listing {}", listingId);
                taskListingRepository.delete(t);
            });
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordTaskPublished(UUID userId, UUID listingId) {
        verificationLevelService.recordListingPublished(userId, "task", listingId);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public PendingFamily savePendingFamily(ChildTask task, Deal deal, UUID payerUserId, UUID childId,
                                           BigDecimal charge, BigDecimal reward) {
        ChildTask savedTask = childTaskRepository.save(task);
        Deal savedDeal = dealRepository.save(deal);
        savedTask.setDealId(savedDeal.getId());
        savedTask = childTaskRepository.save(savedTask);
        escrowPaymentService.registerPendingEscrow(
                savedDeal.getId(), payerUserId, childId, charge,
                BigDecimal.ZERO, reward, BigDecimal.ZERO);
        return new PendingFamily(savedTask, savedDeal);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void rollbackFamily(UUID childTaskId, UUID dealId) {
        if (childTaskId != null) {
            childTaskRepository.findById(childTaskId).ifPresent(childTaskRepository::delete);
        }
        if (dealId != null) {
            dealEscrowRepository.findByDealId(dealId).ifPresent(dealEscrowRepository::delete);
            dealRepository.findById(dealId).ifPresent(dealRepository::delete);
        }
    }
}
