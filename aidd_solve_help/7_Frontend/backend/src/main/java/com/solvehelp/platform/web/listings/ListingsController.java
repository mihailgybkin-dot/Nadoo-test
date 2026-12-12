package com.solvehelp.platform.web.listings;

import com.solvehelp.platform.domain.RentalListing;
import com.solvehelp.platform.domain.TaskListing;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.service.ChatService;
import com.solvehelp.platform.service.DealsService;
import com.solvehelp.platform.service.DisciplineService;
import com.solvehelp.platform.service.EscrowPaymentService;
import com.solvehelp.platform.service.ListingsService;
import com.solvehelp.platform.service.VerificationLevelService;
import com.solvehelp.platform.web.user.UserDisplayName;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import com.solvehelp.platform.security.RateLimitFilter;
import jakarta.servlet.http.HttpServletRequest;

import com.fasterxml.jackson.databind.ObjectMapper;

import com.solvehelp.platform.util.RentalDescriptionMeta;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class ListingsController {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final ListingsService listingsService;
    private final ChatService chatService;
    private final DealsService dealsService;
    private final EscrowPaymentService escrowPaymentService;
    private final UserRepository userRepository;
    private final VerificationLevelService verificationLevelService;
    private final DisciplineService disciplineService;

    /** Каталог в bbox — доступен без авторизации (карта, поиск). */
    @GetMapping("/rental-listings")
    public ResponseEntity<List<Map<String, Object>>> listRentals(
            @RequestParam BigDecimal lat_min,
            @RequestParam BigDecimal lat_max,
            @RequestParam BigDecimal lon_min,
            @RequestParam BigDecimal lon_max) {
        List<RentalListing> list = listingsService.findRentalsInBbox(lat_min, lat_max, lon_min, lon_max);
        List<Map<String, Object>> resp = list.stream()
                .map(r -> RentalListingMapper.toMap(r, false))
                .toList();
        return ResponseEntity.ok(resp);
    }

    @GetMapping("/rental-listings/{id}")
    public ResponseEntity<Map<String, Object>> getRental(@PathVariable UUID id,
                                                         @AuthenticationPrincipal UUID userId) {
        return listingsService.getRentalForViewer(id, userId)
                .map(r -> {
                    Map<String, Object> m = RentalListingMapper.toMap(r, true);
                    userRepository.findById(r.getOwnerId()).ifPresent(u -> {
                        m.put("owner_display_name", UserDisplayName.from(u));
                        if (u.getAvatarUrl() != null && !u.getAvatarUrl().isBlank()) {
                            m.put("owner_avatar_url", u.getAvatarUrl().trim());
                        }
                        if (u.getRatingAvg() != null) {
                            m.put("owner_rating_avg", u.getRatingAvg().doubleValue());
                        }
                        m.put("owner_rating_count", u.getRatingCount() != null ? u.getRatingCount() : 0);
                        if (u.getVerificationStatus() != null && !u.getVerificationStatus().isBlank()) {
                            m.put("owner_verification_status", u.getVerificationStatus().trim());
                        }
                        if (u.getFirstName() != null) {
                            m.put("owner_first_name", u.getFirstName().trim());
                        }
                        if (u.getLastName() != null) {
                            m.put("owner_last_name", u.getLastName().trim());
                        }
                    });
                    return ResponseEntity.ok(m);
                })
                .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/rental-listings/{id}/view")
    public ResponseEntity<Map<String, Object>> viewRental(@PathVariable UUID id,
                                                          @AuthenticationPrincipal UUID userId,
                                                          HttpServletRequest request) {
        return listingsService.recordRentalView(id, userId, RateLimitFilter.clientKey(request))
                .map(count -> {
                    Map<String, Object> body = new java.util.HashMap<>();
                    body.put("view_count", count);
                    return ResponseEntity.ok(body);
                })
                .orElse(ResponseEntity.notFound().build());
    }

    @DeleteMapping("/rental-listings/{id}")
    public ResponseEntity<Void> deleteRentalListing(@PathVariable UUID id,
                                                    @AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        return listingsService.deleteOrHideRentalListingForOwner(id, userId)
                ? ResponseEntity.noContent().build()
                : ResponseEntity.status(409).build();
    }

    /** Снять активное объявление аренды с публикации (без живой сделки/холда). */
    @PostMapping("/rental-listings/{id}/unpublish")
    public ResponseEntity<?> unpublishActiveRentalListing(@PathVariable UUID id,
                                                          @AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        return listingsService.unpublishRentalListingByOwner(id, userId)
                ? ResponseEntity.ok().build()
                : ResponseEntity.badRequest().body(Map.of(
                        "error", "cannot_unpublish",
                        "message", "Не удалось снять объявление с публикации (проверьте статус и активные сделки)."));
    }

    @PatchMapping("/rental-listings/{id}")
    public ResponseEntity<?> patchRentalListing(@PathVariable UUID id,
                                                @AuthenticationPrincipal UUID userId,
                                                @RequestBody Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        String title = body.get("title") != null ? body.get("title").toString() : null;
        String description = body.containsKey("description")
                ? (body.get("description") != null ? body.get("description").toString() : null)
                : null;
        String address = body.containsKey("address")
                ? (body.get("address") != null ? body.get("address").toString() : null)
                : null;
        BigDecimal lat = body.containsKey("latitude") ? toDecimal(body.get("latitude")) : null;
        BigDecimal lon = body.containsKey("longitude") ? toDecimal(body.get("longitude")) : null;
        BigDecimal price = body.containsKey("price_per_period") ? toDecimal(body.get("price_per_period")) : null;
        Object mediaRaw = body.get("media_urls");
        String mediaJson = null;
        String primaryImage = null;
        if (body.containsKey("media_urls")) {
            if (mediaRaw != null) {
                try {
                    mediaJson = OBJECT_MAPPER.writeValueAsString(mediaRaw);
                } catch (Exception ignored) {
                    mediaJson = null;
                }
                primaryImage = MediaUrlsParse.resolvePrimaryImageUrl(mediaRaw, body.get("primary_image_url"));
            } else {
                // Явно очистили медиа
                mediaJson = "[]";
                primaryImage = "";
            }
        }

        // Если передали только одну координату — игнорируем обе (не поломаем пару).
        if ((lat == null) != (lon == null)) {
            lat = null;
            lon = null;
        }

        if (body.containsKey("deposit_amount") && description != null) {
            BigDecimal depositAmount = toDecimal(body.get("deposit_amount"));
            description = RentalDescriptionMeta.upsertDepositLine(
                    description, depositAmount != null ? depositAmount : BigDecimal.ZERO);
        }

        return listingsService.updateRentalListingByOwner(id, userId, title, description, address, lat, lon, price, primaryImage, mediaJson)
                .map(r -> ResponseEntity.ok(RentalListingMapper.toMap(r, true)))
                .orElseGet(() -> ResponseEntity.status(403).body(Map.of("error", "forbidden", "message", "Нет доступа к объявлению")));
    }

    @PostMapping("/rental-listings")
    public ResponseEntity<?> createRental(@AuthenticationPrincipal UUID userId,
                                                           @RequestBody Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        String title = body.get("title") != null ? body.get("title").toString().trim() : null;
        String description = body.get("description") != null ? body.get("description").toString() : null;
        if (body.containsKey("deposit_amount")) {
            BigDecimal depositAmount = toDecimal(body.get("deposit_amount"));
            description = RentalDescriptionMeta.upsertDepositLine(
                    description, depositAmount != null ? depositAmount : BigDecimal.ZERO);
        }
        String address = null;
        if (body.get("address") != null) {
            String a = body.get("address").toString().trim();
            address = a.isEmpty() ? null : a;
        }
        BigDecimal lat = toDecimal(body.get("latitude"));
        BigDecimal lon = toDecimal(body.get("longitude"));
        BigDecimal price = toDecimal(body.get("price_per_period"));
        Object mediaRaw = body.get("media_urls");
        String mediaJson = null;
        if (mediaRaw != null) {
            try {
                mediaJson = OBJECT_MAPPER.writeValueAsString(mediaRaw);
            } catch (Exception ignored) {
                mediaJson = null;
            }
        }
        String primaryImage = MediaUrlsParse.resolvePrimaryImageUrl(mediaRaw, body.get("primary_image_url"));
        if (title == null || title.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "missing_fields", "message", "Заголовок обязателен"));
        }
        if (lat == null || lon == null || price == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "missing_fields", "message", "Укажите широту, долготу и цену"));
        }
        VerificationLevelService.OptionalPublishBlock block = verificationLevelService.checkPublishBlock(userId);
        if (block.blocked()) {
            return ResponseEntity.status(403).body(Map.of(
                    "error", block.code() != null ? block.code() : "verification_required",
                    "message", block.message() != null ? block.message() : "Публикация недоступна"));
        }
        Optional<String> rentalDiscipline = disciplineService.rentalBlockReason(userId);
        if (rentalDiscipline.isPresent()) {
            return ResponseEntity.status(403).body(Map.of(
                    "error", DisciplineService.ERR_DISCIPLINE_BLOCKED,
                    "message", rentalDiscipline.get()));
        }
        UUID supersedes = null;
        Object rawSupersedes = body.get("supersedes_listing_id");
        if (rawSupersedes == null) {
            rawSupersedes = body.get("republish_of");
        }
        if (rawSupersedes != null && !rawSupersedes.toString().isBlank()) {
            try {
                supersedes = UUID.fromString(rawSupersedes.toString().trim());
            } catch (IllegalArgumentException ignored) {
                supersedes = null;
            }
        }
        return listingsService.createRental(userId, title, description, address, primaryImage, mediaJson, lat, lon, price, supersedes)
                .map(r -> ResponseEntity.status(201).body(RentalListingMapper.toMap(r, true)))
                .orElseGet(() -> ResponseEntity.status(500).body(Map.of(
                        "error", "create_failed",
                        "message", "Не удалось опубликовать объявление. Попробуйте ещё раз.")));
    }

    @GetMapping("/task-listings")
    public ResponseEntity<List<Map<String, Object>>> listTasks(
            @RequestParam BigDecimal lat_min,
            @RequestParam BigDecimal lat_max,
            @RequestParam BigDecimal lon_min,
            @RequestParam BigDecimal lon_max,
            @RequestParam(required = false) Boolean child_friendly) {
        List<TaskListing> list = Boolean.TRUE.equals(child_friendly)
                ? listingsService.findChildFriendlyTasksInBbox(lat_min, lat_max, lon_min, lon_max)
                : listingsService.findTasksInBbox(lat_min, lat_max, lon_min, lon_max);
        List<Map<String, Object>> resp = list.stream()
                .map(TaskListingMapper::toBriefMap)
                .toList();
        return ResponseEntity.ok(resp);
    }

    @GetMapping("/task-listings/{id}")
    public ResponseEntity<Map<String, Object>> getTask(@PathVariable UUID id,
                                                         @AuthenticationPrincipal UUID userId) {
        return listingsService.getTaskForViewer(id, userId)
                .map(t -> {
                    Map<String, Object> m = TaskListingMapper.toDetailMap(t);
                    userRepository.findById(t.getCustomerId())
                            .ifPresent(u -> m.put("customer_display_name", UserDisplayName.from(u)));
                    return ResponseEntity.ok(m);
                })
                .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/task-listings/{id}/view")
    public ResponseEntity<Map<String, Object>> viewTask(@PathVariable UUID id,
                                                        @AuthenticationPrincipal UUID userId,
                                                        HttpServletRequest request) {
        return listingsService.recordTaskView(id, userId, RateLimitFilter.clientKey(request))
                .map(count -> {
                    Map<String, Object> body = new java.util.HashMap<>();
                    body.put("view_count", count);
                    return ResponseEntity.ok(body);
                })
                .orElse(ResponseEntity.notFound().build());
    }

    /** Чаты по объявлению (только заказчик): для списка откликов. */
    @GetMapping("/task-listings/{id}/chats")
    public ResponseEntity<List<Map<String, Object>>> taskListingChats(@PathVariable UUID id,
                                                                       @AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        List<ChatService.DealChatsForTaskRow> rows = chatService.listTaskChatsForOwner(id, userId);
        List<Map<String, Object>> resp = rows.stream().map(r -> {
            Map<String, Object> m = new java.util.HashMap<>();
            m.put("chat_id", r.chatId().toString());
            m.put("responder_id", r.responderId().toString());
            return m;
        }).toList();
        return ResponseEntity.ok(resp);
    }

    @DeleteMapping("/task-listings/{id}")
    public ResponseEntity<Void> deleteTaskListing(@PathVariable UUID id,
                                                  @AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        if (listingsService.deleteOrHideTaskListingForOwner(id, userId)) {
            return ResponseEntity.noContent().build();
        }
        // Активное объявление с живым холдом: сначала снять с публикации (возврат холда), затем скрыть.
        if (dealsService.customerUnpublishTaskListing(id, userId)
                && listingsService.deleteOrHideTaskListingForOwner(id, userId)) {
            return ResponseEntity.noContent().build();
        }
        return ResponseEntity.status(409).build();
    }

    /** Снять активное задание с публикации (с возможным штрафом, если исполнитель уже в пути). */
    @PostMapping("/task-listings/{id}/unpublish")
    public ResponseEntity<?> unpublishActiveTaskListing(@PathVariable UUID id,
                                                        @AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        return dealsService.customerUnpublishTaskListing(id, userId)
                ? ResponseEntity.ok().build()
                : ResponseEntity.badRequest().body(Map.of(
                        "error", "cannot_unpublish",
                        "message", "Не удалось снять задание с публикации (проверьте статус, права и баланс)."));
    }

    @PatchMapping("/task-listings/{id}")
    public ResponseEntity<?> patchTaskListing(@PathVariable UUID id,
                                              @AuthenticationPrincipal UUID userId,
                                              @RequestBody Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        String description = body.containsKey("description")
                ? (body.get("description") != null ? body.get("description").toString() : null)
                : null;
        BigDecimal lat = body.containsKey("latitude") ? toDecimal(body.get("latitude")) : null;
        BigDecimal lon = body.containsKey("longitude") ? toDecimal(body.get("longitude")) : null;
        BigDecimal reward = body.containsKey("reward_amount") ? toDecimal(body.get("reward_amount")) : null;
        Boolean childFriendly = body.containsKey("child_friendly") ? (Boolean) body.get("child_friendly") : null;
        Short minAge = body.containsKey("min_age") && body.get("min_age") instanceof Number
                ? ((Number) body.get("min_age")).shortValue()
                : null;
        boolean dueAtProvided = body.containsKey("due_at");
        Instant dueAt = null;
        if (dueAtProvided) {
            Object dueRaw = body.get("due_at");
            if (dueRaw != null && !dueRaw.toString().isBlank()) {
                try {
                    dueAt = Instant.parse(dueRaw.toString());
                } catch (Exception ignored) {
                    dueAt = null;
                }
            } // else explicit null/blank => clear
        }
        Object mediaRaw = body.get("media_urls");
        String mediaJson = null;
        String primaryImage = null;
        if (body.containsKey("media_urls")) {
            if (mediaRaw != null) {
                try {
                    mediaJson = OBJECT_MAPPER.writeValueAsString(mediaRaw);
                } catch (Exception ignored) {
                    mediaJson = null;
                }
                primaryImage = MediaUrlsParse.resolvePrimaryImageUrl(mediaRaw, body.get("primary_image_url"));
            } else {
                mediaJson = "[]";
                primaryImage = "";
            }
        }

        // Если передали только одну координату — игнорируем обе (не поломаем пару).
        if ((lat == null) != (lon == null)) {
            lat = null;
            lon = null;
        }

        return listingsService.updateTaskListingByOwner(id, userId, description, lat, lon, reward, childFriendly, minAge, dueAtProvided, dueAt, primaryImage, mediaJson)
                .map(t -> ResponseEntity.ok(TaskListingMapper.toDetailMap(t)))
                .orElseGet(() -> ResponseEntity.status(403).body(Map.of("error", "forbidden", "message", "Нет доступа к объявлению")));
    }

    @PostMapping("/task-listings")
    public ResponseEntity<?> createTask(@AuthenticationPrincipal UUID userId,
                                        @RequestBody Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        String description = (String) body.get("description");
        BigDecimal lat = toDecimal(body.get("latitude"));
        BigDecimal lon = toDecimal(body.get("longitude"));
        BigDecimal reward = toDecimal(body.get("reward_amount"));
        if (description == null || lat == null || lon == null || reward == null) {
            return ResponseEntity.badRequest().build();
        }
        BigDecimal rewardScaled = reward.setScale(2, RoundingMode.HALF_UP);
        if (rewardScaled.compareTo(BigDecimal.ZERO) <= 0) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "invalid_reward",
                    "message", "Укажите вознаграждение больше 0 ₽."));
        }
        boolean childFriendly = Boolean.TRUE.equals(body.get("child_friendly"));
        Short minAge = body.get("min_age") instanceof Number ? ((Number) body.get("min_age")).shortValue() : null;
        Instant dueAt = null;
        Object dueRaw = body.get("due_at");
        if (dueRaw != null && !dueRaw.toString().isBlank()) {
            try {
                dueAt = Instant.parse(dueRaw.toString());
            } catch (Exception ignored) {
                dueAt = null;
            }
        }
        Object mediaRaw = body.get("media_urls");
        String mediaJson = null;
        if (mediaRaw != null) {
            try {
                mediaJson = OBJECT_MAPPER.writeValueAsString(mediaRaw);
            } catch (Exception ignored) {
                mediaJson = null;
            }
        }
        String primaryImage = MediaUrlsParse.resolvePrimaryImageUrl(mediaRaw, body.get("primary_image_url"));
        VerificationLevelService.OptionalPublishBlock block = verificationLevelService.checkPublishBlock(userId);
        if (block.blocked()) {
            return ResponseEntity.status(403).body(Map.of(
                    "error", block.code() != null ? block.code() : "verification_required",
                    "message", block.message() != null ? block.message() : "Публикация недоступна"));
        }
        Optional<String> taskDiscipline = disciplineService.taskBlockReason(userId);
        if (taskDiscipline.isPresent()) {
            return ResponseEntity.status(403).body(Map.of(
                    "error", DisciplineService.ERR_DISCIPLINE_BLOCKED,
                    "message", taskDiscipline.get()));
        }
        String payMethod = body.get("pay_method") != null ? body.get("pay_method").toString() : "sbp";
        return listingsService.createTask(userId, description, lat, lon, rewardScaled, childFriendly, minAge, dueAt, primaryImage, mediaJson, payMethod)
                .map(result -> {
                    Map<String, Object> bodyOut = new java.util.LinkedHashMap<>(TaskListingMapper.toDetailMap(result.listing()));
                    if (result.payment() != null) {
                        bodyOut.putAll(result.payment());
                    }
                    return ResponseEntity.status(201).body(bodyOut);
                })
                .orElseGet(() -> {
                    String paygineErr = escrowPaymentService.lastPaygineError();
                    String message = (paygineErr != null && !paygineErr.isBlank())
                            ? paygineErr
                            : "Не удалось открыть оплату гаранта. Проверьте карту или СБП и попробуйте ещё раз.";
                    return ResponseEntity.badRequest().body(Map.of(
                            "error", "payment_create_failed",
                            "message", message,
                            "paygine_error", paygineErr != null ? paygineErr : ""));
                });
    }

    private static BigDecimal toDecimal(Object o) {
        if (o == null) return null;
        if (o instanceof Number) return BigDecimal.valueOf(((Number) o).doubleValue());
        if (o instanceof String) return new BigDecimal((String) o);
        return null;
    }
}
