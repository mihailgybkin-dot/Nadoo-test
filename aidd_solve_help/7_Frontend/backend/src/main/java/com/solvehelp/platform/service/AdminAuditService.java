package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.AdminAction;
import com.solvehelp.platform.domain.StaffAccount;
import com.solvehelp.platform.repository.AdminActionRepository;
import com.solvehelp.platform.repository.StaffAccountRepository;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.web.user.UserDisplayName;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AdminAuditService {

    private final AdminActionRepository adminActionRepository;
    private final UserRepository userRepository;
    private final StaffAccountRepository staffAccountRepository;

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

    @Transactional(readOnly = true)
    public Map<String, Object> list(int page, int size) {
        int p = Math.max(page, 0);
        int s = Math.min(Math.max(size, 1), 100);
        Page<AdminAction> result = adminActionRepository.findAllByOrderByCreatedAtDesc(PageRequest.of(p, s));
        List<Map<String, Object>> items = new ArrayList<>();
        for (AdminAction a : result.getContent()) {
            Map<String, Object> m = new HashMap<>();
            m.put("id", a.getId().toString());
            m.put("action", a.getAction());
            m.put("reason", a.getReason() != null ? a.getReason() : "");
            m.put("metadata_json", a.getMetadataJson() != null ? a.getMetadataJson() : "");
            m.put("created_at", a.getCreatedAt().toString());
            if (a.getDealId() != null) {
                m.put("deal_id", a.getDealId().toString());
            }
            if (a.getTargetUserId() != null) {
                m.put("target_user_id", a.getTargetUserId().toString());
            }
            if (a.getAmountRub() != null) {
                m.put("amount_rub", a.getAmountRub().toPlainString());
            }
            StaffAccount staff = staffAccountRepository.findById(a.getAdminUserId()).orElse(null);
            if (staff != null) {
                m.put("admin_display_name", staff.getDisplayName());
                m.put("admin_role", staff.getRole());
                m.put("admin_kind", "staff");
            } else {
                userRepository.findById(a.getAdminUserId()).ifPresent(u ->
                        m.put("admin_display_name", UserDisplayName.from(u)));
                m.put("admin_kind", "user");
            }
            m.put("admin_user_id", a.getAdminUserId().toString());
            items.add(m);
        }
        Map<String, Object> out = new HashMap<>();
        out.put("items", items);
        out.put("page", p);
        out.put("size", s);
        out.put("total", result.getTotalElements());
        return out;
    }
}
