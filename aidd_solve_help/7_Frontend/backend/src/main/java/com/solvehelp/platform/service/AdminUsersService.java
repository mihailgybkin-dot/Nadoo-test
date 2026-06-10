package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.web.user.UserDisplayName;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AdminUsersService {

    private final UserRepository userRepository;
    private final DealRepository dealRepository;

    public Map<String, Object> list(String query, int page, int size) {
        int p = Math.max(page, 0);
        int s = Math.min(Math.max(size, 1), 100);
        String q = query != null ? query.trim() : "";
        Page<User> result;
        if (!q.isEmpty() && q.length() == 36 && q.contains("-")) {
            try {
                UUID id = UUID.fromString(q);
                Optional<User> found = userRepository.findById(id);
                if (found.isPresent()) {
                    result = new org.springframework.data.domain.PageImpl<>(
                            List.of(found.get()), PageRequest.of(p, s), 1);
                } else {
                    result = Page.empty(PageRequest.of(p, s));
                }
            } catch (IllegalArgumentException e) {
                result = userRepository.search(q, PageRequest.of(p, s));
            }
        } else {
            result = userRepository.search(q, PageRequest.of(p, s));
        }
        List<Map<String, Object>> items = result.getContent().stream().map(this::userSummary).toList();
        Map<String, Object> out = new HashMap<>();
        out.put("items", items);
        out.put("page", p);
        out.put("size", s);
        out.put("total", result.getTotalElements());
        out.put("total_pages", result.getTotalPages());
        return out;
    }

    public Optional<Map<String, Object>> detail(UUID userId) {
        return userRepository.findById(userId).map(u -> {
            Map<String, Object> m = userSummary(u);
            List<Map<String, Object>> deals = new ArrayList<>();
            for (Deal d : dealRepository.findByTenantIdOrLandlordIdOrCustomerIdOrExecutorId(
                    userId, userId, userId, userId)) {
                Map<String, Object> dm = new HashMap<>();
                dm.put("id", d.getId().toString());
                dm.put("deal_type", d.getDealType());
                dm.put("status", d.getStatus());
                dm.put("total_amount", d.getTotalAmountRub() != null ? d.getTotalAmountRub().toPlainString() : "0");
                deals.add(dm);
            }
            m.put("deals", deals);
            return m;
        });
    }

    private Map<String, Object> userSummary(User u) {
        Map<String, Object> m = new HashMap<>();
        m.put("id", u.getId().toString());
        m.put("phone", u.getPhone() != null ? u.getPhone() : "");
        m.put("display_name", UserDisplayName.from(u));
        m.put("email", u.getEmail() != null ? u.getEmail() : "");
        m.put("role", u.getRole() != null ? u.getRole() : "USER");
        m.put("verification_status", u.getVerificationStatus());
        m.put("verification_level", u.getVerificationLevel() != null ? u.getVerificationLevel() : 1);
        m.put("registered_at", u.getRegisteredAt() != null ? u.getRegisteredAt().toString() : "");
        BigDecimal bal = u.getBalanceRub() != null ? u.getBalanceRub() : BigDecimal.ZERO;
        m.put("balance_rub", bal.toPlainString());
        return m;
    }
}
