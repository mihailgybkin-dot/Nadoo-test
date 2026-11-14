package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.ClientErrorReport;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.ClientErrorReportRepository;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.web.user.UserDisplayName;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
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
public class ClientErrorReportService {

    private static final int MAX_MESSAGE = 500;
    private static final int MAX_STACK = 8000;
    private static final int MAX_URL = 1000;
    private static final int MAX_UA = 500;
    private static final int MAX_META = 4000;
    private static final long DEDUPE_HOURS = 1;

    private final ClientErrorReportRepository reportRepository;
    private final UserRepository userRepository;
    private final NotificationService notificationService;

    /**
     * Отдельная транзакция: ошибка оплаты должна попасть в журнал админки,
     * даже если вызывающий метод потом откатывает сделку.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void reportPaymentFailure(String source, String message, UUID userId, UUID dealId, String detail) {
        String page = dealId != null ? "/app/deals/" + dealId : null;
        String meta = "{\"deal_id\":\"" + (dealId != null ? dealId : "") + "\",\"detail\":\""
                + truncate((detail == null ? "" : detail).replace("\"", "'"), 800) + "\"}";
        try {
            persistReport(userId, source, message, detail, page, "nadoo-server", meta);
        } catch (Exception e) {
            log.warn("Failed to store payment error in admin journal: {}", e.getMessage());
        }
    }

    @Transactional
    public ClientErrorReport report(UUID userId,
                                    String source,
                                    String message,
                                    String stack,
                                    String pageUrl,
                                    String userAgent,
                                    String clientMetaJson) {
        return persistReport(userId, source, message, stack, pageUrl, userAgent, clientMetaJson);
    }

    private ClientErrorReport persistReport(UUID userId,
                                            String source,
                                            String message,
                                            String stack,
                                            String pageUrl,
                                            String userAgent,
                                            String clientMetaJson) {
        String msg = truncate(nz(message, "Unknown error"), MAX_MESSAGE);
        String src = truncate(nz(source, "unknown").toLowerCase(Locale.ROOT), 40);
        String st = truncate(stack, MAX_STACK);
        String url = truncate(pageUrl, MAX_URL);
        String ua = truncate(userAgent, MAX_UA);
        String meta = truncate(clientMetaJson, MAX_META);
        String fingerprint = sha256(src + "|" + msg + "|" + (url != null ? url : ""));

        Instant since = Instant.now().minus(DEDUPE_HOURS, ChronoUnit.HOURS);
        List<ClientErrorReport> dups = reportRepository.findOpenDuplicates(fingerprint, since, PageRequest.of(0, 1));
        if (!dups.isEmpty()) {
            ClientErrorReport existing = dups.get(0);
            existing.setOccurrenceCount(existing.getOccurrenceCount() + 1);
            if (st != null && !st.isBlank()) {
                existing.setStack(st);
            }
            if (meta != null && !meta.isBlank()) {
                existing.setClientMetaJson(meta);
            }
            if (ClientErrorReport.STATUS_SEEN.equals(existing.getStatus())) {
                existing.setStatus(ClientErrorReport.STATUS_NEW);
            }
            ClientErrorReport saved = reportRepository.save(existing);
            log.warn("Client error (deduped x{}) [{}] {}", saved.getOccurrenceCount(), src, msg);
            return saved;
        }

        ClientErrorReport created = reportRepository.save(ClientErrorReport.builder()
                .status(ClientErrorReport.STATUS_NEW)
                .source(src)
                .message(msg)
                .stack(st)
                .pageUrl(url)
                .userAgent(ua)
                .userId(userId)
                .fingerprint(fingerprint)
                .occurrenceCount(1)
                .clientMetaJson(meta)
                .build());

        try {
            notificationService.notifyAdminsClientError(created.getId(), msg, userId);
        } catch (Exception e) {
            log.warn("Failed to notify admins about client error: {}", e.getMessage());
        }
        log.warn("Client error reported [{}] user={} msg={}", src, userId, msg);
        return created;
    }

    @Transactional(readOnly = true)
    public long openCount() {
        return reportRepository.countByStatusIn(List.of(
                ClientErrorReport.STATUS_NEW,
                ClientErrorReport.STATUS_SEEN));
    }

    @Transactional(readOnly = true)
    public Map<String, Object> list(String status, int page, int size) {
        int p = Math.max(page, 0);
        int s = Math.min(Math.max(size, 1), 100);
        String st = status != null ? status.trim().toLowerCase(Locale.ROOT) : "open";
        PageRequest pr = PageRequest.of(p, s);
        Page<ClientErrorReport> result;
        if ("new".equals(st) || "seen".equals(st) || "resolved".equals(st)) {
            result = reportRepository.findByStatusOrderByUpdatedAtDesc(st, pr);
        } else if ("all".equals(st)) {
            result = reportRepository.findAllByOrderByUpdatedAtDesc(pr);
        } else {
            result = reportRepository.findByStatusInOrderByUpdatedAtDesc(
                    List.of(ClientErrorReport.STATUS_NEW, ClientErrorReport.STATUS_SEEN), pr);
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
        return reportRepository.findById(id).map(this::toDetail);
    }

    @Transactional
    public boolean markSeen(UUID id) {
        ClientErrorReport r = reportRepository.findById(id).orElse(null);
        if (r == null) {
            return false;
        }
        if (ClientErrorReport.STATUS_NEW.equals(r.getStatus())) {
            r.setStatus(ClientErrorReport.STATUS_SEEN);
            reportRepository.save(r);
        }
        return true;
    }

    @Transactional
    public boolean resolve(UUID adminId, UUID id, String note) {
        ClientErrorReport r = reportRepository.findById(id).orElse(null);
        if (r == null) {
            return false;
        }
        applyResolved(r, adminId, note);
        reportRepository.save(r);
        return true;
    }

    @Transactional
    public int resolveMany(UUID adminId, List<UUID> ids, String note) {
        if (adminId == null || ids == null || ids.isEmpty()) {
            return 0;
        }
        List<UUID> unique = ids.stream()
                .filter(id -> id != null)
                .distinct()
                .limit(100)
                .toList();
        if (unique.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (ClientErrorReport r : reportRepository.findAllById(unique)) {
            if (ClientErrorReport.STATUS_RESOLVED.equals(r.getStatus())) {
                continue;
            }
            applyResolved(r, adminId, note);
            reportRepository.save(r);
            count++;
        }
        return count;
    }

    private void applyResolved(ClientErrorReport r, UUID adminId, String note) {
        r.setStatus(ClientErrorReport.STATUS_RESOLVED);
        r.setResolvedAt(Instant.now());
        r.setResolvedByAdminId(adminId);
        r.setResolutionNote(note != null ? truncate(note, 2000) : null);
    }

    public String copyText(ClientErrorReport r) {
        StringBuilder sb = new StringBuilder();
        sb.append("Nadoo client error report\n");
        sb.append("========================\n");
        sb.append("id: ").append(r.getId()).append('\n');
        sb.append("status: ").append(r.getStatus()).append('\n');
        sb.append("source: ").append(r.getSource()).append('\n');
        sb.append("count: ").append(r.getOccurrenceCount()).append('\n');
        sb.append("created_at: ").append(r.getCreatedAt()).append('\n');
        sb.append("updated_at: ").append(r.getUpdatedAt()).append('\n');
        sb.append("message: ").append(r.getMessage()).append('\n');
        sb.append("url: ").append(nz(r.getPageUrl(), "—")).append('\n');
        sb.append("user_agent: ").append(nz(r.getUserAgent(), "—")).append('\n');
        if (r.getUserId() != null) {
            User u = userRepository.findById(r.getUserId()).orElse(null);
            sb.append("user_id: ").append(r.getUserId()).append('\n');
            if (u != null) {
                sb.append("user: ").append(UserDisplayName.from(u))
                        .append(" · ").append(nz(u.getPhone(), ""))
                        .append(" · ").append(nz(u.getEmail(), "")).append('\n');
            }
        } else {
            sb.append("user_id: — (anonymous / not logged in)\n");
        }
        sb.append("--- stack ---\n");
        sb.append(nz(r.getStack(), "(нет)")).append('\n');
        sb.append("--- meta ---\n");
        sb.append(nz(r.getClientMetaJson(), "{}")).append('\n');
        return sb.toString();
    }

    private Map<String, Object> toSummary(ClientErrorReport r) {
        Map<String, Object> m = new HashMap<>();
        m.put("id", r.getId().toString());
        m.put("status", r.getStatus());
        m.put("source", r.getSource());
        m.put("message", r.getMessage());
        m.put("page_url", r.getPageUrl());
        m.put("user_id", r.getUserId() != null ? r.getUserId().toString() : null);
        m.put("occurrence_count", r.getOccurrenceCount());
        m.put("created_at", r.getCreatedAt() != null ? r.getCreatedAt().toString() : null);
        m.put("updated_at", r.getUpdatedAt() != null ? r.getUpdatedAt().toString() : null);
        return m;
    }

    private Map<String, Object> toDetail(ClientErrorReport r) {
        Map<String, Object> m = toSummary(r);
        m.put("stack", r.getStack());
        m.put("user_agent", r.getUserAgent());
        m.put("fingerprint", r.getFingerprint());
        m.put("client_meta_json", r.getClientMetaJson());
        m.put("copy_text", copyText(r));
        m.put("resolved_at", r.getResolvedAt() != null ? r.getResolvedAt().toString() : null);
        m.put("resolution_note", r.getResolutionNote());
        if (r.getUserId() != null) {
            userRepository.findById(r.getUserId()).ifPresent(u -> {
                m.put("user_display_name", UserDisplayName.from(u));
                m.put("user_phone", u.getPhone());
                m.put("user_email", u.getEmail());
            });
        }
        return m;
    }

    private static String nz(String s, String def) {
        return s != null && !s.isBlank() ? s : def;
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        if (t.length() <= max) {
            return t;
        }
        return t.substring(0, max);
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
