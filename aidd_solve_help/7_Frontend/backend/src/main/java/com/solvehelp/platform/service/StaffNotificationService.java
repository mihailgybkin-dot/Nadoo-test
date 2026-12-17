package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.StaffAccount;
import com.solvehelp.platform.domain.StaffNotification;
import com.solvehelp.platform.repository.StaffAccountRepository;
import com.solvehelp.platform.repository.StaffNotificationRepository;
import com.solvehelp.platform.security.StaffRoles;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

@Service
@RequiredArgsConstructor
public class StaffNotificationService {

    private final StaffAccountRepository staffAccountRepository;
    private final StaffNotificationRepository staffNotificationRepository;

    /** Обращения: владелец / админ / поддержка. */
    private static final Set<String> SUPPORT_ROLES = Set.of(
            StaffRoles.OWNER, StaffRoles.TECH_COFOUNDER, StaffRoles.ADMIN, StaffRoles.SUPPORT);

    /** Ошибки и безопасность: операционные роли, не CEO. */
    private static final Set<String> OPS_ROLES = Set.of(
            StaffRoles.OWNER, StaffRoles.TECH_COFOUNDER, StaffRoles.ADMIN);

    @Transactional
    public void notifyActiveStaff(Set<String> roles, String type, String title, String body, String payloadJson) {
        List<StaffAccount> active = staffAccountRepository.findByStatus(StaffAccount.STATUS_ACTIVE);
        for (StaffAccount s : active) {
            if (roles != null && !roles.contains(s.getRole())) {
                continue;
            }
            staffNotificationRepository.save(StaffNotification.builder()
                    .staffId(s.getId())
                    .type(type)
                    .title(title)
                    .body(body)
                    .payloadJson(payloadJson)
                    .build());
        }
    }

    public void notifySupportStaff(String type, String title, String body, String payloadJson) {
        notifyActiveStaff(SUPPORT_ROLES, type, title, body, payloadJson);
    }

    public void notifyOpsStaff(String type, String title, String body, String payloadJson) {
        notifyActiveStaff(OPS_ROLES, type, title, body, payloadJson);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> listForStaff(UUID staffId, int limit) {
        int size = Math.min(Math.max(limit, 1), 50);
        List<StaffNotification> rows = staffNotificationRepository
                .findByStaffIdOrderByCreatedAtDesc(staffId, PageRequest.of(0, size));
        long unread = staffNotificationRepository.countByStaffIdAndReadAtIsNull(staffId);
        List<Map<String, Object>> items = new ArrayList<>();
        for (StaffNotification n : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", n.getId().toString());
            m.put("type", n.getType());
            m.put("title", n.getTitle());
            m.put("body", n.getBody());
            m.put("payload_json", n.getPayloadJson());
            m.put("read_at", n.getReadAt() != null ? n.getReadAt().toString() : null);
            m.put("created_at", n.getCreatedAt() != null ? n.getCreatedAt().toString() : null);
            items.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("unread_count", unread);
        out.put("items", items);
        return out;
    }

    @Transactional(readOnly = true)
    public long unreadCount(UUID staffId) {
        return staffNotificationRepository.countByStaffIdAndReadAtIsNull(staffId);
    }

    @Transactional
    public Optional<StaffNotification> markRead(UUID notificationId, UUID staffId) {
        return staffNotificationRepository.findById(notificationId)
                .filter(n -> staffId.equals(n.getStaffId()))
                .map(n -> {
                    if (n.getReadAt() == null) {
                        n.setReadAt(Instant.now());
                        return staffNotificationRepository.save(n);
                    }
                    return n;
                });
    }

    @Transactional
    public int markAllRead(UUID staffId) {
        return staffNotificationRepository.markAllReadForStaff(staffId, Instant.now());
    }
}
