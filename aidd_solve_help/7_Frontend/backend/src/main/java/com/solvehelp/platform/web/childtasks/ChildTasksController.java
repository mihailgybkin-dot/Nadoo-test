package com.solvehelp.platform.web.childtasks;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.solvehelp.platform.domain.ChildTask;
import com.solvehelp.platform.service.ChildTasksService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/child-tasks")
@RequiredArgsConstructor
public class ChildTasksController {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final ChildTasksService childTasksService;

    @GetMapping
    public ResponseEntity<List<Map<String, Object>>> list(@AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        List<Map<String, Object>> resp = childTasksService.listForUser(userId).stream()
                .map(this::taskToMap)
                .toList();
        return ResponseEntity.ok(resp);
    }

    @PostMapping
    public ResponseEntity<?> create(@AuthenticationPrincipal UUID userId,
                                    @RequestBody Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        String description = (String) body.get("description");
        Object r = body.get("reward_amount");
        Object c = body.get("child_id");
        if (description == null || c == null) return ResponseEntity.badRequest().build();
        BigDecimal reward = r != null ? BigDecimal.valueOf(((Number) r).doubleValue()) : BigDecimal.ZERO;
        UUID childId = UUID.fromString(c.toString());
        String taskMediaJson = urlsJsonFromBody(body, "task_media_urls");
        String payMethod = body.get("pay_method") != null ? body.get("pay_method").toString() : "sbp";
        return childTasksService.create(userId, description, reward, childId, taskMediaJson, payMethod)
                .<ResponseEntity<?>>map(result -> {
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("id", result.task().getId().toString());
                    out.put("status", result.task().getStatus());
                    if (result.payment() != null) {
                        out.putAll(result.payment());
                    }
                    return ResponseEntity.status(201).body(out);
                })
                .orElseGet(() -> ResponseEntity.badRequest().body(Map.of("message",
                        "Не удалось открыть оплату. Привяжите карту в детском кабинете и попробуйте ещё раз.")));
    }

    @PostMapping("/{id}/response")
    public ResponseEntity<Void> response(@AuthenticationPrincipal UUID userId,
                                         @PathVariable UUID id,
                                         @RequestBody(required = false) Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        String b = body != null && body.get("body") != null ? String.valueOf(body.get("body")) : null;
        String v = body != null && body.get("voice_url") != null ? String.valueOf(body.get("voice_url")) : null;
        String respMedia = body != null ? urlsJsonFromBody(body, "response_media_urls") : null;
        boolean ok = childTasksService.response(id, userId, b, v, respMedia);
        return ok ? ResponseEntity.ok().build() : ResponseEntity.badRequest().build();
    }

    @PostMapping("/{id}/confirm")
    public ResponseEntity<Void> confirm(@AuthenticationPrincipal UUID userId,
                                        @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        boolean ok = childTasksService.confirm(id, userId);
        return ok ? ResponseEntity.ok().build() : ResponseEntity.badRequest().build();
    }

    @PostMapping("/{id}/decline")
    public ResponseEntity<Void> decline(@AuthenticationPrincipal UUID userId,
                                        @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        boolean ok = childTasksService.decline(id, userId);
        return ok ? ResponseEntity.ok().build() : ResponseEntity.badRequest().build();
    }

    private Map<String, Object> taskToMap(ChildTask t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", t.getId().toString());
        m.put("parent_id", t.getParentId().toString());
        m.put("child_id", t.getChildId().toString());
        m.put("description", t.getDescription());
        m.put("reward_amount", t.getRewardAmount());
        m.put("status", t.getStatus());
        m.put("response_body", t.getResponseBody() != null ? t.getResponseBody() : "");
        m.put("response_voice_url", t.getResponseVoiceUrl() != null ? t.getResponseVoiceUrl() : "");
        m.put("task_media_json", t.getTaskMediaJson() != null ? t.getTaskMediaJson() : "");
        m.put("response_media_json", t.getResponseMediaJson() != null ? t.getResponseMediaJson() : "");
        m.put("created_at", t.getCreatedAt() != null ? t.getCreatedAt().toString() : "");
        m.put("completed_at", t.getCompletedAt() != null ? t.getCompletedAt().toString() : "");
        m.put("declined_at", t.getDeclinedAt() != null ? t.getDeclinedAt().toString() : "");
        return m;
    }

    private static String urlsJsonFromBody(Map<String, Object> body, String key) {
        Object v = body.get(key);
        if (v == null) {
            return null;
        }
        if (v instanceof List<?> list) {
            List<String> urls = new ArrayList<>();
            for (Object o : list) {
                if (o == null) {
                    continue;
                }
                String s = String.valueOf(o).trim();
                if (!s.isEmpty()) {
                    urls.add(s);
                }
            }
            try {
                return OBJECT_MAPPER.writeValueAsString(urls);
            } catch (JsonProcessingException e) {
                return "[]";
            }
        }
        return null;
    }
}
