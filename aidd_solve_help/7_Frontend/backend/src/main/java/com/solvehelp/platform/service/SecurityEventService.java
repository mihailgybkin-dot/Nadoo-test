package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.SecurityEvent;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.SecurityEventRepository;
import com.solvehelp.platform.repository.StaffAccountRepository;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.web.user.UserDisplayName;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class SecurityEventService {

    private static final long DEDUPE_MINUTES = 30;
    private static final int AUTH_FAILURE_NOTIFY_THRESHOLD = 3;

    private final SecurityEventRepository eventRepository;
    private final UserRepository userRepository;
    private final StaffAccountRepository staffAccountRepository;
    private final NotificationService notificationService;

    @Transactional
    public void reportAuthFailure(String channel, String targetLogin, String ip, String userAgent, String path) {
        String msg = String.format("Неудачный вход (%s) для «%s» с IP %s",
                nz(channel, "auth"), nz(targetLogin, "—"), nz(ip, "—"));
        upsert(SecurityEvent.TYPE_AUTH_FAILURE,
                SecurityEvent.SEVERITY_WARN,
                "Попытка входа",
                msg,
                path,
                ip,
                userAgent,
                targetLogin,
                null,
                "{\"channel\":\"" + esc(channel) + "\"}",
                AUTH_FAILURE_NOTIFY_THRESHOLD);
    }

    @Transactional
    public void reportAuthLockout(String channel, String targetLogin, String ip, String userAgent, String path) {
        String msg = String.format("Аккаунт/IP временно заблокирован после серии неудачных попыток (%s). Цель: «%s», IP %s",
                nz(channel, "auth"), nz(targetLogin, "—"), nz(ip, "—"));
        upsert(SecurityEvent.TYPE_AUTH_LOCKOUT,
                SecurityEvent.SEVERITY_CRITICAL,
                "Блокировка после брутфорса",
                msg,
                path,
                ip,
                userAgent,
                targetLogin,
                null,
                "{\"channel\":\"" + esc(channel) + "\",\"action\":\"lockout\"}",
                1);
    }

    @Transactional
    public void reportRateLimit(String path, String ip, String userAgent, String bucket) {
        String msg = String.format("Превышен лимит запросов на %s с IP %s",
                nz(path, "—"), nz(ip, "—"));
        String severity = path != null && path.startsWith("/auth/")
                ? SecurityEvent.SEVERITY_WARN
                : SecurityEvent.SEVERITY_INFO;
        upsert(SecurityEvent.TYPE_RATE_LIMIT,
                severity,
                "Rate limit",
                msg,
                path,
                ip,
                userAgent,
                null,
                null,
                "{\"bucket\":\"" + esc(bucket) + "\"}",
                path != null && path.startsWith("/auth/") ? 1 : 5);
    }

    @Transactional
    public void reportAdminAction(UUID actorId, String action, String message, String detailsJson) {
        String actor = actorId != null
                ? staffAccountRepository.findById(actorId)
                        .map(s -> s.getDisplayName() + " (сотрудник)")
                        .or(() -> userRepository.findById(actorId).map(UserDisplayName::from))
                        .orElse(actorId.toString())
                : "—";
        String msg = message != null ? message : ("Критичное админ-действие: " + action);
        upsert(SecurityEvent.TYPE_ADMIN_ACTION,
                SecurityEvent.SEVERITY_CRITICAL,
                "Админ-действие: " + nz(action, "unknown"),
                msg + " (кто: " + actor + ")",
                "/admin",
                null,
                null,
                null,
                actorId,
                detailsJson,
                1);
    }

    @Transactional
    public void reportAdminProbe(String path, String ip, String userAgent) {
        String msg = String.format("Попытка доступа к админке без прав: %s с IP %s",
                nz(path, "/admin"), nz(ip, "—"));
        upsert(SecurityEvent.TYPE_ADMIN_PROBE,
                SecurityEvent.SEVERITY_WARN,
                "Зонд админки",
                msg,
                path,
                ip,
                userAgent,
                null,
                null,
                null,
                3);
    }

    private void upsert(String eventType,
                        String severity,
                        String title,
                        String message,
                        String path,
                        String ip,
                        String userAgent,
                        String targetLogin,
                        UUID userId,
                        String detailsJson,
                        int notifyAfterCount) {
        String fp = sha256(eventType + "|" + nz(path, "") + "|" + nz(ip, "") + "|" + nz(targetLogin, ""));
        Instant since = Instant.now().minus(DEDUPE_MINUTES, ChronoUnit.MINUTES);
        List<SecurityEvent> dups = eventRepository.findOpenDuplicates(fp, since, PageRequest.of(0, 1));
        if (!dups.isEmpty()) {
            SecurityEvent existing = dups.get(0);
            int next = existing.getOccurrenceCount() + 1;
            existing.setOccurrenceCount(next);
            existing.setMessage(truncate(message, 1000));
            if (detailsJson != null && !detailsJson.isBlank()) {
                existing.setDetailsJson(truncate(detailsJson, 4000));
            }
            if (severityRank(severity) > severityRank(existing.getSeverity())) {
                existing.setSeverity(severity);
            }
            if (SecurityEvent.STATUS_SEEN.equals(existing.getStatus())) {
                existing.setStatus(SecurityEvent.STATUS_NEW);
            }
            SecurityEvent saved = eventRepository.save(existing);
            if (next == notifyAfterCount || (next > notifyAfterCount && next % 10 == 0)
                    || SecurityEvent.SEVERITY_CRITICAL.equals(severity)) {
                notifySafe(saved);
            }
            log.warn("Security event (x{}) [{}] {}", next, eventType, message);
            return;
        }

        SecurityEvent created = eventRepository.save(SecurityEvent.builder()
                .status(SecurityEvent.STATUS_NEW)
                .severity(severity)
                .eventType(eventType)
                .title(truncate(title, 200))
                .message(truncate(message, 1000))
                .sourcePath(truncate(path, 200))
                .ipAddress(truncate(ip, 64))
                .userAgent(truncate(userAgent, 500))
                .targetLogin(truncate(targetLogin, 200))
                .userId(userId)
                .fingerprint(fp)
                .occurrenceCount(1)
                .detailsJson(truncate(detailsJson, 4000))
                .build());

        if (notifyAfterCount <= 1 || SecurityEvent.SEVERITY_CRITICAL.equals(severity)) {
            notifySafe(created);
        }
        log.warn("Security event [{}] {}", eventType, message);
    }

    private void notifySafe(SecurityEvent e) {
        try {
            notificationService.notifyAdminsSecurityEvent(e.getId(), e.getSeverity(), e.getTitle(), e.getMessage());
        } catch (Exception ex) {
            log.warn("Failed to notify admins about security event: {}", ex.getMessage());
        }
    }

    @Transactional(readOnly = true)
    public long openCount() {
        return eventRepository.countByStatusIn(List.of(
                SecurityEvent.STATUS_NEW,
                SecurityEvent.STATUS_SEEN));
    }

    @Transactional(readOnly = true)
    public Map<String, Object> list(String status, int page, int size) {
        int p = Math.max(page, 0);
        int s = Math.min(Math.max(size, 1), 100);
        String st = status != null ? status.trim().toLowerCase(Locale.ROOT) : "open";
        PageRequest pr = PageRequest.of(p, s);
        Page<SecurityEvent> result;
        if ("new".equals(st) || "seen".equals(st) || "resolved".equals(st)) {
            result = eventRepository.findByStatusOrderByUpdatedAtDesc(st, pr);
        } else if ("all".equals(st)) {
            result = eventRepository.findAllByOrderByUpdatedAtDesc(pr);
        } else {
            result = eventRepository.findByStatusInOrderByUpdatedAtDesc(
                    List.of(SecurityEvent.STATUS_NEW, SecurityEvent.STATUS_SEEN), pr);
        }
        Map<String, Object> out = new HashMap<>();
        out.put("items", result.getContent().stream().map(this::toSummary).toList());
        out.put("page", p);
        out.put("size", s);
        out.put("total", result.getTotalElements());
        return out;
    }

    @Transactional(readOnly = true)
    public Optional<Map<String, Object>> detail(UUID id) {
        return eventRepository.findById(id).map(this::toDetail);
    }

    @Transactional
    public boolean markSeen(UUID id) {
        SecurityEvent e = eventRepository.findById(id).orElse(null);
        if (e == null) {
            return false;
        }
        if (SecurityEvent.STATUS_NEW.equals(e.getStatus())) {
            e.setStatus(SecurityEvent.STATUS_SEEN);
            eventRepository.save(e);
        }
        return true;
    }

    @Transactional
    public boolean resolve(UUID adminId, UUID id, String note) {
        SecurityEvent e = eventRepository.findById(id).orElse(null);
        if (e == null) {
            return false;
        }
        e.setStatus(SecurityEvent.STATUS_RESOLVED);
        e.setResolvedAt(Instant.now());
        e.setResolvedByAdminId(adminId);
        e.setResolutionNote(note != null ? truncate(note, 2000) : null);
        eventRepository.save(e);
        return true;
    }

    public String copyText(SecurityEvent e) {
        StringBuilder sb = new StringBuilder();
        sb.append("Nadoo security event\n");
        sb.append("====================\n");
        sb.append("id: ").append(e.getId()).append('\n');
        sb.append("status: ").append(e.getStatus()).append('\n');
        sb.append("severity: ").append(e.getSeverity()).append('\n');
        sb.append("type: ").append(e.getEventType()).append('\n');
        sb.append("count: ").append(e.getOccurrenceCount()).append('\n');
        sb.append("created_at: ").append(e.getCreatedAt()).append('\n');
        sb.append("updated_at: ").append(e.getUpdatedAt()).append('\n');
        sb.append("title: ").append(e.getTitle()).append('\n');
        sb.append("message: ").append(e.getMessage()).append('\n');
        sb.append("path: ").append(nz(e.getSourcePath(), "—")).append('\n');
        sb.append("ip: ").append(nz(e.getIpAddress(), "—")).append('\n');
        sb.append("user_agent: ").append(nz(e.getUserAgent(), "—")).append('\n');
        sb.append("target_login: ").append(nz(e.getTargetLogin(), "—")).append('\n');
        if (e.getUserId() != null) {
            User u = userRepository.findById(e.getUserId()).orElse(null);
            sb.append("user_id: ").append(e.getUserId()).append('\n');
            if (u != null) {
                sb.append("user: ").append(UserDisplayName.from(u)).append('\n');
            }
        }
        sb.append("--- details ---\n");
        sb.append(nz(e.getDetailsJson(), "{}")).append('\n');
        return sb.toString();
    }

    private Map<String, Object> toSummary(SecurityEvent e) {
        Map<String, Object> m = new HashMap<>();
        m.put("id", e.getId().toString());
        m.put("status", e.getStatus());
        m.put("severity", e.getSeverity());
        m.put("event_type", e.getEventType());
        m.put("title", e.getTitle());
        m.put("message", e.getMessage());
        m.put("source_path", e.getSourcePath());
        m.put("ip_address", e.getIpAddress());
        m.put("target_login", e.getTargetLogin());
        m.put("occurrence_count", e.getOccurrenceCount());
        m.put("created_at", e.getCreatedAt() != null ? e.getCreatedAt().toString() : null);
        m.put("updated_at", e.getUpdatedAt() != null ? e.getUpdatedAt().toString() : null);
        return m;
    }

    private Map<String, Object> toDetail(SecurityEvent e) {
        Map<String, Object> m = toSummary(e);
        m.put("user_agent", e.getUserAgent());
        m.put("user_id", e.getUserId() != null ? e.getUserId().toString() : null);
        m.put("fingerprint", e.getFingerprint());
        m.put("details_json", e.getDetailsJson());
        m.put("copy_text", copyText(e));
        m.put("resolved_at", e.getResolvedAt() != null ? e.getResolvedAt().toString() : null);
        m.put("resolution_note", e.getResolutionNote());
        return m;
    }

    private static int severityRank(String s) {
        if (SecurityEvent.SEVERITY_CRITICAL.equals(s)) return 3;
        if (SecurityEvent.SEVERITY_WARN.equals(s)) return 2;
        return 1;
    }

    private static String nz(String s, String def) {
        return s != null && !s.isBlank() ? s : def;
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        String t = s.trim();
        return t.length() <= max ? t : t.substring(0, max);
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "'");
    }

    private static String sha256(String input) {
        try {
            byte[] dig = MessageDigest.getInstance("SHA-256")
                    .digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(dig);
        } catch (Exception e) {
            return Integer.toHexString(input.hashCode());
        }
    }
}
