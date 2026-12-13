package com.solvehelp.platform.web.user;

import com.solvehelp.platform.domain.RentalListing;
import com.solvehelp.platform.domain.TaskListing;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.domain.WalletLedgerEntry;
import com.solvehelp.platform.repository.DealChatRepository;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.RentalListingRepository;
import com.solvehelp.platform.repository.TaskListingRepository;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.repository.WalletLedgerEntryRepository;
import com.solvehelp.platform.service.AccountDeletionService;
import com.solvehelp.platform.service.AdminBootstrapService;
import com.solvehelp.platform.service.ChatService;
import com.solvehelp.platform.service.ChildProfilePolicy;
import com.solvehelp.platform.service.ChildPublicIdService;
import com.solvehelp.platform.service.DealReviewService;
import com.solvehelp.platform.service.DealsService;
import com.solvehelp.platform.service.DisciplineService;
import com.solvehelp.platform.service.ListingsService;
import com.solvehelp.platform.service.NadoMarketService;
import com.solvehelp.platform.service.NotificationService;
import com.solvehelp.platform.service.PushNotificationService;
import com.solvehelp.platform.service.VerificationLevelService;
import com.solvehelp.platform.service.WalletService;
import com.solvehelp.platform.domain.UserDisciplineEvent;
import com.solvehelp.platform.domain.UserDisciplineState;
import com.solvehelp.platform.web.listings.RentalListingMapper;
import com.solvehelp.platform.web.listings.TaskListingMapper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@RestController
@RequestMapping("/users/me")
@RequiredArgsConstructor
public class UserController {

    private final UserRepository userRepository;
    private final RentalListingRepository rentalListingRepository;
    private final TaskListingRepository taskListingRepository;
    private final DealChatRepository dealChatRepository;
    private final DealRepository dealRepository;
    private final ChatService chatService;
    private final ListingsService listingsService;
    private final DealsService dealsService;
    private final DealReviewService dealReviewService;
    private final WalletLedgerEntryRepository walletLedgerEntryRepository;
    private final NadoMarketService nadoMarketService;
    private final ChildPublicIdService childPublicIdService;
    private final VerificationLevelService verificationLevelService;
    private final AccountDeletionService accountDeletionService;
    private final PushNotificationService pushNotificationService;
    private final NotificationService notificationService;
    private final AdminBootstrapService adminBootstrapService;
    private final WalletService walletService;
    private final DisciplineService disciplineService;

    @GetMapping
    public ResponseEntity<Map<String, Object>> me(@AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        return userRepository.findById(userId)
                .map(existing -> {
                    verificationLevelService.syncLegalLevelFromSubscription(userId);
                    User u = userRepository.findById(userId).orElse(existing);
                    java.util.Map<String, Object> result = new java.util.HashMap<>();
                    result.put("id", u.getId().toString());
                    result.put("phone", u.getPhone() != null ? u.getPhone() : "");
                    result.put("first_name", u.getFirstName() != null ? u.getFirstName() : "");
                    result.put("last_name", u.getLastName() != null ? u.getLastName() : "");
                    result.put("middle_name", u.getMiddleName() != null ? u.getMiddleName() : "");
                    result.put("nickname", u.getNickname() != null ? u.getNickname() : "");
                    result.put("display_name", UserDisplayName.from(u));
                    result.put("legal_full_name", UserDisplayName.legalFio(u));
                    result.put("email", u.getEmail() != null ? u.getEmail() : "");
                    result.put("verification_status", u.getVerificationStatus());
                    result.put("verification_level", u.getVerificationLevel() != null ? u.getVerificationLevel() : 1);
                    result.put("email_verified", u.isEmailVerified());
                    result.put("has_password", u.getPasswordHash() != null && !u.getPasswordHash().isBlank());
                    result.put("has_pin", u.getPinHash() != null && !u.getPinHash().isBlank());
                    result.put("wallet_card_attached", u.getWalletPaymentMethodId() != null && !u.getWalletPaymentMethodId().isBlank());
                    result.put("wallet_card_title", u.getWalletCardTitle() != null ? u.getWalletCardTitle() : "");
                    result.put("wallet_card_last4", u.getWalletCardLast4() != null ? u.getWalletCardLast4() : "");
                    result.put("vk_linked", u.getVkUserId() != null && !u.getVkUserId().isBlank());
                    result.put("account_type", u.getAccountType() != null ? u.getAccountType() : "individual");
                    result.put("listings_remaining_this_month", verificationLevelService.remainingListingsThisMonth(u.getId()));
                    result.put("registered_at", u.getRegisteredAt().toString());
                    result.put("role", u.getRole() != null ? u.getRole() : "USER");
                    result.put("is_platform_owner", adminBootstrapService.isPlatformOwner(u));
                    result.put("date_of_birth", u.getDateOfBirth() != null ? u.getDateOfBirth().toString() : null);
                    result.put("parent_id", u.getParentId() != null ? u.getParentId().toString() : null);
                    result.put("gender", u.getGender() != null ? u.getGender() : null);
                    result.put("child_mascot", u.getChildMascot() != null ? u.getChildMascot() : null);
                    result.put("nadlik_balance", nadoMarketService.nadlikBalanceForCurrentMascot(u));
                    result.put("child_profile_features", ChildProfilePolicy.isMinor(u));
                    result.put("child_account_mode", ChildProfilePolicy.isChildAccount(u));
                    result.put("child_onboarding_complete", ChildProfilePolicy.childOnboardingComplete(u));
                    result.put("child_public_id", u.getChildPublicId() != null ? u.getChildPublicId() : "");
                    result.put("preferred_coin", u.getPreferredCoin() != null ? u.getPreferredCoin() : "");
                    result.put("child_card_link_requested", u.isChildCardLinkRequested());
                    result.put("child_card_parent_approved", u.isChildCardParentApproved());
                    result.put("child_payout_bound", u.getChildPayoutDestination() != null && !u.getChildPayoutDestination().isBlank());
                    result.put("child_payout_type", u.getChildPayoutType() != null ? u.getChildPayoutType() : "");
                    if (ChildProfilePolicy.isChildAccount(u) && (u.getChildPublicId() == null || u.getChildPublicId().isBlank())) {
                        result.put("child_public_id", childPublicIdService.ensureForUser(u));
                    }
                    BigDecimal bal = u.getBalanceRub() != null ? u.getBalanceRub() : BigDecimal.ZERO;
                    BigDecimal fr = u.getFrozenBalanceRub() != null ? u.getFrozenBalanceRub() : BigDecimal.ZERO;
                    result.put("balance_rub", bal.toPlainString());
                    result.put("frozen_balance_rub", fr.toPlainString());
                    /** Доступный + замороженный (до вычета заморозки «общий» капитал пользователя). */
                    result.put("portfolio_total_rub", bal.add(fr).toPlainString());
                    walletService.backfillMissingDealEarnings(u.getId());
                    BigDecimal earnedAll = walletLedgerEntryRepository.sumEarningsAllTime(u.getId());
                    result.put("earned_all_time_rub", earnedAll != null ? earnedAll.toPlainString() : "0");
                    List<Map<String, Object>> frozenHolds = new ArrayList<>();
                    frozenHolds.addAll(listingsService.frozenHoldsForCustomer(u.getId()));
                    frozenHolds.addAll(dealsService.frozenRentalHoldsForTenant(u.getId()));
                    result.put("frozen_holds", frozenHolds);
                    result.put("rating_avg", u.getRatingAvg() != null ? u.getRatingAvg().toPlainString() : "");
                    result.put("rating_count", u.getRatingCount() != null ? u.getRatingCount() : 0);
                    result.put("avatar_url", u.getAvatarUrl() != null ? u.getAvatarUrl() : "");
                    ZoneId z = ZoneId.of("Europe/Moscow");
                    ZonedDateTime now = ZonedDateTime.now(z);
                    ZonedDateTime monthStart = now.withDayOfMonth(1).truncatedTo(ChronoUnit.DAYS);
                    Instant from = monthStart.toInstant();
                    Instant to = monthStart.plusMonths(1).toInstant();
                    BigDecimal inc = walletLedgerEntryRepository.sumEarningsInRange(u.getId(), from, to);
                    BigDecimal exp = walletLedgerEntryRepository.sumDebitInRange(u.getId(), from, to);
                    result.put("wallet_month_income_rub", inc != null ? inc.toPlainString() : "0");
                    result.put("wallet_month_expense_rub", exp != null ? exp.toPlainString() : "0");
                    result.put("discipline", disciplineService.snapshotForUser(userId));
                    return ResponseEntity.ok(result);
                })
                .orElse(ResponseEntity.notFound().build());
    }

    /** История дисциплинарных событий по шкале task|rental. */
    @GetMapping("/discipline-events")
    public ResponseEntity<?> disciplineEvents(@AuthenticationPrincipal UUID userId,
                                              @RequestParam(defaultValue = "task") String scale) {
        if (userId == null) return ResponseEntity.status(401).build();
        String sc = scale != null ? scale.trim().toLowerCase() : UserDisciplineState.SCALE_TASK;
        if (!UserDisciplineState.SCALE_TASK.equals(sc) && !UserDisciplineState.SCALE_RENTAL.equals(sc)) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "invalid_scale",
                    "message", "scale должен быть task или rental"));
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (UserDisciplineEvent e : disciplineService.events(userId, sc)) {
            Map<String, Object> m = new HashMap<>();
            m.put("id", e.getId().toString());
            m.put("scale", e.getScale());
            m.put("role", e.getRole() != null ? e.getRole() : "");
            m.put("event_type", e.getEventType());
            m.put("reason_code", e.getReasonCode());
            m.put("family_key", e.getFamilyKey() != null ? e.getFamilyKey() : "");
            m.put("status", e.getStatus());
            m.put("month_ym", e.getMonthYm());
            m.put("deal_id", e.getDealId() != null ? e.getDealId().toString() : "");
            m.put("created_at", e.getCreatedAt() != null ? e.getCreatedAt().toString() : "");
            m.put("block_to", e.getBlockTo() != null ? e.getBlockTo().toString() : "");
            m.put("overturned_at", e.getOverturnedAt() != null ? e.getOverturnedAt().toString() : "");
            out.add(m);
        }
        return ResponseEntity.ok(Map.of(
                "scale", sc,
                "events", out,
                "snapshot", disciplineService.snapshotForUser(userId).get(sc)));
    }

    /** История операций по демо-кошельку (для экрана «Кошелёк»). */
    @GetMapping("/wallet-ledger")
    public ResponseEntity<List<Map<String, Object>>> walletLedger(@AuthenticationPrincipal UUID userId,
                                                                  @RequestParam(defaultValue = "80") int limit) {
        if (userId == null) return ResponseEntity.status(401).build();
        int lim = Math.min(Math.max(limit, 1), 200);
        List<WalletLedgerEntry> rows = walletLedgerEntryRepository.findByUserIdOrderByCreatedAtDesc(userId);
        List<Map<String, Object>> out = new ArrayList<>();
        int n = 0;
        for (WalletLedgerEntry e : rows) {
            if (n >= lim) break;
            out.add(walletLedgerEntryToMap(e));
            n++;
        }
        return ResponseEntity.ok(out);
    }

    /** Отзывы после сделок: оставленные вами и полученные вами. */
    @GetMapping("/reviews")
    public ResponseEntity<Map<String, Object>> myReviews(@AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok(dealReviewService.getReviewsForProfile(userId));
    }

    private static Map<String, Object> walletLedgerEntryToMap(WalletLedgerEntry e) {
        Map<String, Object> m = new HashMap<>();
        m.put("id", e.getId().toString());
        m.put("direction", e.getDirection());
        m.put("category", e.getCategory());
        m.put("title", e.getTitle() != null ? e.getTitle() : "");
        m.put("amount_rub", e.getAmountRub().toPlainString());
        m.put("deal_id", e.getDealId() != null ? e.getDealId().toString() : "");
        m.put("task_listing_id", e.getTaskListingId() != null ? e.getTaskListingId().toString() : "");
        m.put("rental_listing_id", e.getRentalListingId() != null ? e.getRentalListingId().toString() : "");
        m.put("created_at", e.getCreatedAt().toString());
        return m;
    }

    /** Ребёнок запрашивает у родителя разрешение привязать карту. */
    @PostMapping("/child-card-request")
    public ResponseEntity<?> requestChildCard(@AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        User u = userRepository.findById(userId).orElse(null);
        if (u == null) return ResponseEntity.notFound().build();
        if (!ChildProfilePolicy.isChildAccount(u)) {
            return ResponseEntity.badRequest().body(Map.of("message", "Доступно только детским аккаунтам"));
        }
        if (u.getParentId() == null) {
            return ResponseEntity.badRequest().body(Map.of("message", "Сначала привяжите родителя"));
        }
        if (u.isChildCardParentApproved()) {
            return ResponseEntity.ok(Map.of("ok", true, "message", "Карта уже разрешена"));
        }
        u.setChildCardLinkRequested(true);
        userRepository.save(u);
        if (u.getParentId() != null) {
            notificationService.notifyParentChildCardLinkRequest(u.getParentId(), u.getId());
        }
        return ResponseEntity.ok(Map.of("ok", true, "message", "Запрос отправлен родителю"));
    }

    @PatchMapping
    public ResponseEntity<?> updateMe(@AuthenticationPrincipal UUID userId,
                                      @RequestBody Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        User u = userRepository.findById(userId).orElse(null);
        if (u == null) return ResponseEntity.notFound().build();
        if (body.containsKey("first_name")) u.setFirstName(body.get("first_name") != null ? body.get("first_name").toString().trim() : null);
        if (body.containsKey("last_name")) u.setLastName(body.get("last_name") != null ? body.get("last_name").toString().trim() : null);
        if (body.containsKey("middle_name")) {
            Object mn = body.get("middle_name");
            u.setMiddleName(mn != null && !mn.toString().isBlank() ? mn.toString().trim() : null);
        }
        if (body.containsKey("nickname")) {
            Object nick = body.get("nickname");
            if (nick == null || nick.toString().isBlank()) {
                return ResponseEntity.badRequest().body(Map.of("message", "Укажите никнейм"));
            }
            String n = nick.toString().trim();
            if (n.length() > 80) {
                return ResponseEntity.badRequest().body(Map.of("message", "Никнейм слишком длинный (до 80 символов)"));
            }
            u.setNickname(n);
        }
        if (body.containsKey("email")) {
            String email = body.get("email") != null ? body.get("email").toString().trim() : null;
            u.setEmail(email != null && !email.isEmpty() ? email : null);
        }
        if (body.containsKey("phone")) {
            Object pv = body.get("phone");
            String phone = pv != null ? pv.toString().trim() : "";
            if (phone.isEmpty()) {
                return ResponseEntity.badRequest().body(Map.of("message", "Укажите номер телефона"));
            }
            if (!phone.matches("\\+?[0-9]{10,15}")) {
                return ResponseEntity.badRequest().body(Map.of("message", "Неверный формат номера"));
            }
            Optional<User> existing = userRepository.findByPhone(phone);
            if (existing.isPresent() && !existing.get().getId().equals(userId)) {
                return ResponseEntity.status(409).body(Map.of("message", "Этот номер уже привязан к другому аккаунту"));
            }
            u.setPhone(phone);
        }
        if (body.containsKey("date_of_birth")) {
            Object dob = body.get("date_of_birth");
            if (dob == null || dob.toString().isBlank()) {
                u.setDateOfBirth(null);
            } else {
                try {
                    u.setDateOfBirth(LocalDate.parse(dob.toString().trim()));
                } catch (Exception e) {
                    return ResponseEntity.badRequest().body(Map.of("message", "Некорректная дата рождения (формат ГГГГ-ММ-ДД)"));
                }
            }
        }
        if (body.containsKey("gender")) {
            Object gv = body.get("gender");
            String oldGender = u.getGender();
            if (gv == null || gv.toString().isBlank()) {
                u.setGender(null);
            } else {
                String g = gv.toString().trim().toLowerCase();
                if (!"female".equals(g) && !"male".equals(g)) {
                    return ResponseEntity.badRequest().body(Map.of("message", "Пол: female или male"));
                }
                u.setGender(g);
            }
            if (u.getGender() != null && (oldGender == null || !oldGender.equals(u.getGender()))) {
                nadoMarketService.removeIncompatibleEquipment(userId, u.getGender());
            }
        }
        if (body.containsKey("avatar_url")) {
            Object av = body.get("avatar_url");
            if (av == null || av.toString().isBlank()) {
                u.setAvatarUrl(null);
            } else {
                String s = av.toString().trim();
                if (s.length() > 4096) {
                    return ResponseEntity.badRequest().body(Map.of("message", "Слишком длинный адрес аватара"));
                }
                if (!s.startsWith("/v1/uploads/")
                        && !s.startsWith("data:image/")
                        && !s.startsWith("http://")
                        && !s.startsWith("https://")) {
                    return ResponseEntity.badRequest().body(Map.of("message", "Некорректный URL аватара"));
                }
                u.setAvatarUrl(s);
            }
        }
        if (body.containsKey("child_mascot") || body.containsKey("mascot")) {
            Object mv = body.containsKey("child_mascot") ? body.get("child_mascot") : body.get("mascot");
            if (!ChildProfilePolicy.canUseChildProfileFeatures(u)) {
                return ResponseEntity.badRequest().body(Map.of("message", "Персонаж доступен только для детского аккаунта"));
            }
            if (mv == null || mv.toString().isBlank()) {
                u.setChildMascot(null);
            } else {
                String m = mv.toString().trim().toLowerCase();
                if (!ChildProfilePolicy.isAllowedMascot(m)) {
                    return ResponseEntity.badRequest().body(Map.of("message", "Некорректный персонаж"));
                }
                if (!ChildProfilePolicy.isChildAccount(u)) {
                    if (u.getGender() == null || u.getGender().isBlank()) {
                        return ResponseEntity.badRequest().body(Map.of("message", "Сначала укажите пол (female/male)"));
                    }
                    if (!ChildProfilePolicy.mascotMatchesGender(m, u.getGender())) {
                        return ResponseEntity.badRequest().body(Map.of("message", "Персонаж не подходит выбранному полу"));
                    }
                }
                u.setChildMascot(m);
            }
        }
        if (body.containsKey("preferred_coin")) {
            Object cv = body.get("preferred_coin");
            if (!ChildProfilePolicy.canUseChildProfileFeatures(u)) {
                return ResponseEntity.badRequest().body(Map.of("message", "Монетка доступна только для детского аккаунта"));
            }
            if (cv == null || cv.toString().isBlank()) {
                u.setPreferredCoin(null);
            } else {
                String c = cv.toString().trim().toLowerCase();
                if (!ChildProfilePolicy.isAllowedCoin(c)) {
                    return ResponseEntity.badRequest().body(Map.of("message", "Некорректная монетка"));
                }
                u.setPreferredCoin(c);
            }
        }
        userRepository.save(u);
        return ResponseEntity.ok().build();
    }

    @GetMapping("/rental-listings")
    public ResponseEntity<List<Map<String, Object>>> myRentalListings(@AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        List<RentalListing> list = rentalListingRepository.findByOwnerId(userId).stream()
                .filter(r -> !r.isHiddenFromOwnerList())
                .toList();
        List<Map<String, Object>> resp = list.stream()
                .map(r -> RentalListingMapper.toMap(r, true))
                .toList();
        return ResponseEntity.ok(resp);
    }

    /** Объявления арендодателя, скрытые из списка «Мои» (удалённые). */
    @GetMapping("/rental-listings/hidden")
    public ResponseEntity<List<Map<String, Object>>> myHiddenRentalListings(@AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        List<RentalListing> list = rentalListingRepository.findByOwnerId(userId).stream()
                .filter(RentalListing::isHiddenFromOwnerList)
                .filter(r -> {
                    String ar = r.getArchivedReason() != null ? r.getArchivedReason().trim() : "";
                    return !"purged".equalsIgnoreCase(ar);
                })
                .toList();
        List<Map<String, Object>> resp = list.stream()
                .map(r -> RentalListingMapper.toMap(r, true))
                .toList();
        return ResponseEntity.ok(resp);
    }

    @GetMapping("/task-listings")
    public ResponseEntity<List<Map<String, Object>>> myTaskListings(@AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        List<TaskListing> list = taskListingRepository.findByCustomerId(userId).stream()
                .filter(t -> !t.isHiddenFromOwnerList())
                .toList();
        List<Map<String, Object>> resp = list.stream()
                .map(t -> {
                    Map<String, Object> m = TaskListingMapper.toDetailMap(t);
                    m.put("task_response_count", dealChatRepository.countByTaskListingId(t.getId()));
                    m.put("pending_customer_review", isPendingCustomerReview(t));
                    return m;
                })
                .toList();
        return ResponseEntity.ok(resp);
    }

    /** Объявления заказчика, скрытые им из списка «Мои» (удалённые с точки зрения владельца). */
    @GetMapping("/task-listings/hidden")
    public ResponseEntity<List<Map<String, Object>>> myHiddenTaskListings(@AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        List<TaskListing> list = taskListingRepository.findByCustomerId(userId).stream()
                .filter(TaskListing::isHiddenFromOwnerList)
                .filter(t -> {
                    String ar = t.getArchivedReason() != null ? t.getArchivedReason().trim() : "";
                    return !"purged".equalsIgnoreCase(ar);
                })
                .toList();
        List<Map<String, Object>> resp = list.stream()
                .map(t -> {
                    Map<String, Object> m = TaskListingMapper.toDetailMap(t);
                    m.put("task_response_count", dealChatRepository.countByTaskListingId(t.getId()));
                    m.put("pending_customer_review", false);
                    return m;
                })
                .toList();
        return ResponseEntity.ok(resp);
    }

    /**
     * Объявления, на которые текущий пользователь откликнулся (есть чат как исполнитель).
     * Для «Мои задания» у исполнителя: вкладка «На рассмотрении» без обхода через GET /chats и N запросов карточки.
     */
    @GetMapping("/responded-task-listings")
    public ResponseEntity<List<Map<String, Object>>> respondedTaskListings(@AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        List<UUID> ids = dealChatRepository.findDistinctTaskListingIdsByResponderId(userId);
        List<Map<String, Object>> resp = new ArrayList<>();
        for (UUID tid : ids) {
            Optional<TaskListing> opt = listingsService.getTaskForViewer(tid, userId);
            if (opt.isEmpty()) continue;
            TaskListing t = opt.get();
            Map<String, Object> m = TaskListingMapper.toDetailMap(t);
            m.put("task_response_count", dealChatRepository.countByTaskListingId(t.getId()));
            m.put("pending_customer_review", false);
            m.put("pending_responder_review", isPendingResponderReview(t, userId));
            m.put("not_selected_executor", listingsService.isResponderNotChosenForTaskListing(t.getId(), userId));
            resp.add(m);
        }
        return ResponseEntity.ok(resp);
    }

    /**
     * Исполнитель ждёт решения заказчика: режим choose, нет «живой» сделки с другим исходом,
     * текущий пользователь ещё не закреплён как executor в draft/active/pending_confirmation.
     */
    private boolean isPendingResponderReview(TaskListing t, UUID responderId) {
        String st = t.getListingStatus() != null ? t.getListingStatus() : "open";
        if ("archived".equals(st)) {
            return false;
        }
        String desc = t.getDescription() != null ? t.getDescription() : "";
        if (!chatService.isChooseAssignmentModeDescription(desc)) {
            return false;
        }
        UUID lid = t.getId();
        boolean iAmSelectedExecutor = dealRepository.findByTaskListingId(lid).stream()
                .filter(d -> "task".equals(d.getDealType()))
                .anyMatch(d -> responderId.equals(d.getExecutorId())
                        && List.of("draft", "active", "pending_confirmation", "pending_payment", "pending_escrow").contains(d.getStatus()));
        if (iAmSelectedExecutor) {
            return false;
        }
        return !dealRepository.existsByTaskListingIdAndStatusIn(lid,
                List.of("draft", "active", "pending_confirmation", "pending_payment", "pending_escrow"));
    }

    @PostMapping("/push-token")
    public ResponseEntity<Map<String, Object>> registerPushToken(@AuthenticationPrincipal UUID userId,
                                                                  @RequestBody Map<String, String> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        String token = body != null ? body.get("token") : null;
        String platform = body != null ? body.get("platform") : null;
        if (token == null || token.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("ok", false, "message", "token required"));
        }
        pushNotificationService.registerToken(userId, platform, token);
        return ResponseEntity.ok(Map.of("ok", true));
    }

    @DeleteMapping("/push-token")
    public ResponseEntity<Map<String, Object>> removePushTokens(@AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        pushNotificationService.removeAllForUser(userId);
        return ResponseEntity.ok(Map.of("ok", true));
    }

    /** Удаление аккаунта: анонимизация ПДн, аудит, блокировка при активных сделках/средствах. */
    @DeleteMapping
    public ResponseEntity<?> deleteAccount(@AuthenticationPrincipal UUID userId,
                                           @RequestBody(required = false) Map<String, String> body,
                                           HttpServletRequest request) {
        if (userId == null) {
            return ResponseEntity.status(401).build();
        }
        String reason = body != null ? body.get("reason") : null;
        Optional<AccountDeletionService.DeletionBlocker> blocker = accountDeletionService.deleteAccount(
                userId, reason, request.getRemoteAddr(), request.getHeader("User-Agent"));
        if (blocker.isPresent()) {
            AccountDeletionService.DeletionBlocker b = blocker.get();
            return ResponseEntity.badRequest().body(Map.of(
                    "ok", false,
                    "code", b.code(),
                    "message", b.message()));
        }
        return ResponseEntity.ok(Map.of("ok", true));
    }

    /**
     * Заказчик ещё не закрепил исполнителя: режим choose, есть отклики (чаты), нет «живой» сделки,
     * либо статус объявления уже pending_selection.
     */
    private boolean isPendingCustomerReview(TaskListing t) {
        String st = t.getListingStatus() != null ? t.getListingStatus() : "open";
        if ("archived".equals(st)) {
            return false;
        }
        if ("pending_selection".equals(st)) {
            return true;
        }
        long chats = dealChatRepository.countByTaskListingId(t.getId());
        if (chats == 0) {
            return false;
        }
        String desc = t.getDescription() != null ? t.getDescription() : "";
        if (!chatService.isChooseAssignmentModeDescription(desc)) {
            return false;
        }
        return !dealRepository.existsByTaskListingIdAndStatusIn(t.getId(),
                List.of("draft", "active", "pending_confirmation", "pending_payment", "pending_escrow"));
    }
}
