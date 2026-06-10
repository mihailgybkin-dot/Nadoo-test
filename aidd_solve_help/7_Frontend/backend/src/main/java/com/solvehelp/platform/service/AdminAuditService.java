package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.AdminAction;
import com.solvehelp.platform.repository.AdminActionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AdminAuditService {

    private final AdminActionRepository adminActionRepository;

    @Transactional
    public void log(UUID adminUserId, String action, UUID dealId, UUID targetUserId,
                    BigDecimal amountRub, String reason, String metadataJson) {
        adminActionRepository.save(AdminAction.builder()
                .adminUserId(adminUserId)
                .dealId(dealId)
                .targetUserId(targetUserId)
                .action(action)
                .amountRub(amountRub)
                .reason(reason)
                .metadataJson(metadataJson)
                .build());
    }
}
