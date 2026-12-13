package com.solvehelp.platform.service;

import com.solvehelp.platform.config.PlatformFinanceProperties;
import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.RentalListing;
import com.solvehelp.platform.domain.TaskListing;
import com.solvehelp.platform.domain.UserDisciplineState;
import com.solvehelp.platform.repository.DealChatRepository;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.RentalListingRepository;
import com.solvehelp.platform.repository.TaskListingRepository;
import com.solvehelp.platform.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
@RequiredArgsConstructor
public class ListingsService {

    private final RentalListingRepository rentalListingRepository;
    private final TaskListingRepository taskListingRepository;
    private final UserRepository userRepository;
    private final DealRepository dealRepository;
    private final DealChatRepository dealChatRepository;
    private final EscrowPaymentService escrowPaymentService;
    private final VerificationLevelService verificationLevelService;
    private final PlatformFinanceProperties financeProperties;
    private final TaskPublishCommitter taskPublishCommitter;
    private final DisciplineService disciplineService;
    private final GeocodeService geocodeService;

    /** Один и тот же человек не увеличивает счётчик чаще раза в полчаса. */
    private static final long VIEW_WINDOW_MS = 30L * 60L * 1000L;
    private final ConcurrentHashMap<String, Long> recentViews = new ConcurrentHashMap<>();

    public boolean canPublishListing(UUID userId) {
        return verificationLevelService.canPublishListing(userId);
    }

    @Transactional
    public Optional<RentalListing> createRental(UUID userId, String title, String description, String address,
                                                String primaryImageUrl,
                                                String mediaUrlsJson,
                                                BigDecimal lat, BigDecimal lon, BigDecimal pricePerPeriod) {
        return createRental(userId, title, description, address, primaryImageUrl, mediaUrlsJson, lat, lon, pricePerPeriod, null);
    }

    /**
     * @param supersedesListingId при повторной публикации — снять старое объявление с каталога,
     *                            иначе остаются фантомные дубликаты (одинаковые карточки в карусели).
     */
    @Transactional
    public Optional<RentalListing> createRental(UUID userId, String title, String description, String address,
                                                String primaryImageUrl,
                                                String mediaUrlsJson,
                                                BigDecimal lat, BigDecimal lon, BigDecimal pricePerPeriod,
                                                UUID supersedesListingId) {
        if (!canPublishListing(userId)) return Optional.empty();
        if (disciplineService.isBlocked(userId, UserDisciplineState.SCALE_RENTAL)) {
            return Optional.empty();
        }
        GeocodeService.LatLon pin = geocodeService.resolveForListing(address, lat, lon);
        RentalListing r = RentalListing.builder()
                .ownerId(userId)
                .title(title)
                .description(description)
                .address(address)
                .primaryImageUrl(primaryImageUrl)
                .mediaUrlsJson(mediaUrlsJson)
                .latitude(pin.lat())
                .longitude(pin.lon())
                .pricePerPeriod(pricePerPeriod)
                .moderationStatus("approved")
                .build();
        RentalListing saved = rentalListingRepository.save(r);
        verificationLevelService.recordListingPublished(userId, "rental", saved.getId());
        if (supersedesListingId != null && !supersedesListingId.equals(saved.getId())) {
            archiveRentalListingByOwner(supersedesListingId, userId);
        }
        // Схлопнуть прочие open-дубли того же хозяина/точки/названия (старые republish без supersedes).
        collapseOpenDuplicateRentalsForOwner(userId, saved.getId(), title, pin.lat(), pin.lon());
        return Optional.of(saved);
    }

    /** Оставляет newest open, остальные с тем же owner+title+координатами — archived/cancelled. */
    @Transactional
    public int collapseOpenDuplicateRentalsForOwner(UUID ownerId, UUID keepId, String title,
                                                    BigDecimal lat, BigDecimal lon) {
        if (ownerId == null || keepId == null || title == null || title.isBlank() || lat == null || lon == null) {
            return 0;
        }
        String normTitle = title.trim();
        int n = 0;
        for (RentalListing other : rentalListingRepository.findByOwnerId(ownerId)) {
            if (other == null || other.getId() == null || keepId.equals(other.getId())) {
                continue;
            }
            if (!"open".equals(other.getListingStatus())) {
                continue;
            }
            if (other.getTitle() == null || !normTitle.equalsIgnoreCase(other.getTitle().trim())) {
                continue;
            }
            if (other.getLatitude() == null || other.getLongitude() == null) {
                continue;
            }
            if (other.getLatitude().subtract(lat).abs().compareTo(new BigDecimal("0.00015")) > 0) {
                continue;
            }
            if (other.getLongitude().subtract(lon).abs().compareTo(new BigDecimal("0.00015")) > 0) {
                continue;
            }
            if (archiveRentalListingByOwner(other.getId(), ownerId)) {
                n++;
            }
        }
        return n;
    }

    public record TaskPublishResult(TaskListing listing, Map<String, Object> payment) {}

    /**
     * Публикация задания: карта заказчика → холд гаранта. В ленте после оплаты.
     * Сначала коммит listing/deal/escrow (как бронь аренды), затем Paygine вне TX.
     */
    public Optional<TaskPublishResult> createTask(UUID userId, String description, BigDecimal lat, BigDecimal lon,
                                            BigDecimal rewardAmount, boolean childFriendly, Short minAge,
                                            Instant dueAt,
                                            String primaryImageUrl,
                                            String mediaUrlsJson,
                                            String payMethod) {
        if (!canPublishListing(userId)) return Optional.empty();
        if (disciplineService.isBlocked(userId, UserDisciplineState.SCALE_TASK)) {
            return Optional.empty();
        }
        BigDecimal reward = rewardAmount != null ? rewardAmount.setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO;
        if (reward.compareTo(BigDecimal.ZERO) <= 0) {
            return Optional.empty();
        }
        boolean cardRail = payMethod != null && "card".equalsIgnoreCase(payMethod.trim());
        var covered = financeProperties.rentalOrTaskCover(reward, cardRail);
        BigDecimal guest = covered.guestOrFamilyFeeRub();
        BigDecimal host = covered.hostFeeRub();
        BigDecimal charge = covered.chargeRub();
        TaskListing t = TaskListing.builder()
                .customerId(userId)
                .description(description)
                .latitude(lat)
                .longitude(lon)
                .rewardAmount(reward)
                .childFriendly(childFriendly)
                .minAge(minAge)
                .dueAt(dueAt)
                .primaryImageUrl(primaryImageUrl)
                .mediaUrlsJson(mediaUrlsJson)
                .listingStatus("pending_payment")
                .moderationStatus("approved")
                .build();
        Deal deal = Deal.builder()
                .dealType("task")
                .status("pending_escrow")
                .customerId(userId)
                .totalAmountRub(charge)
                .escrowFirstPeriodRub(reward)
                .guestFeeRub(guest)
                .hostFeeRub(host)
                .paymentRail(cardRail ? RentalCardPaymentService.RAIL_PAYGINE : RentalCardPaymentService.RAIL_PAYGINE_SBP)
                .startedAt(Instant.now())
                .build();
        TaskPublishCommitter.PendingTask pending =
                taskPublishCommitter.savePendingTask(t, deal, userId, charge, reward);
        Optional<Map<String, Object>> pay =
                escrowPaymentService.initiateDealPayment(pending.deal().getId(), userId);
        if (pay.isEmpty()) {
            taskPublishCommitter.rollbackTask(pending.listing().getId(), pending.deal().getId());
            return Optional.empty();
        }
        taskPublishCommitter.recordTaskPublished(userId, pending.listing().getId());
        Map<String, Object> payment = new HashMap<>(pay.get());
        payment.put("deal_id", pending.deal().getId().toString());
        return Optional.of(new TaskPublishResult(pending.listing(), payment));
    }

    private static String firstLineTitle(String description) {
        if (description == null) return "Задание";
        String line = description.split("\\R", 2)[0].trim();
        if (line.length() > 120) {
            return line.substring(0, 117) + "...";
        }
        return line.isEmpty() ? "Задание" : line;
    }

    public List<RentalListing> findRentalsInBbox(BigDecimal latMin, BigDecimal latMax, BigDecimal lonMin, BigDecimal lonMax) {
        return rentalListingRepository.findByBbox(latMin, latMax, lonMin, lonMax);
    }

    public List<TaskListing> findTasksInBbox(BigDecimal latMin, BigDecimal latMax, BigDecimal lonMin, BigDecimal lonMax) {
        return taskListingRepository.findByBbox(latMin, latMax, lonMin, lonMax);
    }

    public List<TaskListing> findChildFriendlyTasksInBbox(BigDecimal latMin, BigDecimal latMax, BigDecimal lonMin, BigDecimal lonMax) {
        return taskListingRepository.findChildFriendlyByBbox(latMin, latMax, lonMin, lonMax);
    }

    public Optional<RentalListing> getRental(UUID id) {
        return rentalListingRepository.findById(id);
    }

    /**
     * Публичная карточка: снятые с публикации видит только владелец.
     */
    public Optional<RentalListing> getRentalForViewer(UUID id, UUID viewerId) {
        Optional<RentalListing> opt = rentalListingRepository.findById(id);
        if (opt.isEmpty()) {
            return Optional.empty();
        }
        RentalListing r = opt.get();
        if (!isModerationVisibleForRental(r, viewerId)) {
            return Optional.empty();
        }
        if (!"archived".equals(r.getListingStatus())) {
            return Optional.of(r);
        }
        if (viewerId != null && viewerId.equals(r.getOwnerId())) {
            return Optional.of(r);
        }
        // Завершённые сделки: арендатор и арендодатель должны видеть карточку даже если объявление снято.
        if (viewerId != null && dealRepository.isUserInRentalDeal(id, viewerId)) {
            return Optional.of(r);
        }
        return Optional.empty();
    }

    /** Открытие карточки аренды. Владелец свой просмотр не увеличивает. */
    @Transactional
    public Optional<Long> recordRentalView(UUID id, UUID viewerId, String clientKey) {
        Optional<RentalListing> opt = getRentalForViewer(id, viewerId);
        if (opt.isEmpty()) return Optional.empty();
        RentalListing listing = opt.get();
        boolean own = viewerId != null && viewerId.equals(listing.getOwnerId());
        if (!own && claimView("rental:" + id + ":" + viewerKey(viewerId, clientKey))) {
            rentalListingRepository.incrementViewCount(id);
            return rentalListingRepository.findById(id).map(RentalListing::getViewCount);
        }
        return Optional.of(listing.getViewCount());
    }

    /** Открытие карточки задания. Заказчик свой просмотр не увеличивает. */
    @Transactional
    public Optional<Long> recordTaskView(UUID id, UUID viewerId, String clientKey) {
        Optional<TaskListing> opt = getTaskForViewer(id, viewerId);
        if (opt.isEmpty()) return Optional.empty();
        TaskListing listing = opt.get();
        boolean own = viewerId != null && viewerId.equals(listing.getCustomerId());
        if (!own && claimView("task:" + id + ":" + viewerKey(viewerId, clientKey))) {
            taskListingRepository.incrementViewCount(id);
            return taskListingRepository.findById(id).map(TaskListing::getViewCount);
        }
        return Optional.of(listing.getViewCount());
    }

    private boolean claimView(String key) {
        long now = System.currentTimeMillis();
        if (recentViews.size() > 20_000) {
            recentViews.entrySet().removeIf(entry -> now - entry.getValue() > VIEW_WINDOW_MS);
        }
        Long previous = recentViews.get(key);
        if (previous != null && now - previous < VIEW_WINDOW_MS) {
            return false;
        }
        recentViews.put(key, now);
        return true;
    }

    private static String viewerKey(UUID viewerId, String clientKey) {
        if (viewerId != null) return "user:" + viewerId;
        String ip = clientKey == null || clientKey.isBlank() ? "unknown" : clientKey.trim();
        return "ip:" + ip;
    }

    /**
     * Снятие объявления аренды: нет незавершённых сделок и незакрытых финансовых обязательств.
     * Archive сам не инициирует finance close.
     */
    @Transactional
    public boolean archiveRentalListingByOwner(UUID listingId, UUID ownerId) {
        RentalListing r = rentalListingRepository.findById(listingId).orElse(null);
        if (r == null || !ownerId.equals(r.getOwnerId())) {
            return false;
        }
        if ("archived".equals(r.getListingStatus())) {
            return false;
        }
        if (escrowPaymentService.rentalListingHasOpenFinancialObligation(listingId)) {
            return false;
        }
        boolean completedDeal = dealRepository.existsByRentalListingIdAndStatusIn(listingId,
                List.of("completed"));
        r.setListingStatus("archived");
        r.setArchivedReason(completedDeal ? "completed" : "cancelled");
        rentalListingRepository.save(r);
        return true;
    }

    /**
     * Владелец снимает активное объявление аренды с публикации (каталог).
     * Не скрывает карточку в «Удалённых» — только archive; при живой сделке/холде — отказ.
     */
    @Transactional
    public boolean unpublishRentalListingByOwner(UUID listingId, UUID ownerId) {
        return archiveRentalListingByOwner(listingId, ownerId);
    }

    /**
     * Убрать архивное объявление аренды из списка владельца (запись в БД сохраняется).
     */
    @Transactional
    public boolean hideArchivedRentalListingFromOwner(UUID listingId, UUID ownerId) {
        RentalListing r = rentalListingRepository.findById(listingId).orElse(null);
        if (r == null || !ownerId.equals(r.getOwnerId())) {
            return false;
        }
        if (!"archived".equals(r.getListingStatus())) {
            return false;
        }
        if (r.isHiddenFromOwnerList()) {
            return true;
        }
        r.setHiddenFromOwnerList(true);
        rentalListingRepository.save(r);
        return true;
    }

    /**
     * Снятие с публикации или скрытие архивного объявления у владельца (аналог заданий).
     * Повторный вызов из «Удалённых» (уже hidden) — окончательно убирает карточку (archived_reason=purged).
     */
    @Transactional
    public boolean deleteOrHideRentalListingForOwner(UUID listingId, UUID ownerId) {
        RentalListing r = rentalListingRepository.findById(listingId).orElse(null);
        if (r == null || !ownerId.equals(r.getOwnerId())) {
            return false;
        }
        if ("archived".equals(r.getListingStatus()) && r.isHiddenFromOwnerList()) {
            markRentalDealsHiddenForOwner(listingId, ownerId);
            r.setArchivedReason("purged");
            rentalListingRepository.save(r);
            return true;
        }
        if ("archived".equals(r.getListingStatus())) {
            markRentalDealsHiddenForOwner(listingId, ownerId);
            return hideArchivedRentalListingFromOwner(listingId, ownerId);
        }
        if (!archiveRentalListingByOwner(listingId, ownerId)) {
            return false;
        }
        markRentalDealsHiddenForOwner(listingId, ownerId);
        return hideArchivedRentalListingFromOwner(listingId, ownerId);
    }

    private void markRentalDealsHiddenForOwner(UUID listingId, UUID ownerId) {
        for (Deal d : dealRepository.findByRentalListingId(listingId)) {
            if (ownerId.equals(d.getLandlordId())
                    && ("completed".equals(d.getStatus()) || d.getCompletedAt() != null
                    || "cancelled".equals(d.getStatus()))) {
                d.setHiddenFromLandlordList(true);
                dealRepository.save(d);
            }
        }
    }

    /**
     * Редактирование объявления аренды владельцем.
     * Разрешено только для неархивных (open) и для archived тоже (чтобы можно было поправить и вернуть позже),
     * но без бизнес-ограничений по сделкам (MVP). В проде можно запретить правки при активных сделках.
     */
    @Transactional
    public Optional<RentalListing> updateRentalListingByOwner(
            UUID listingId,
            UUID ownerId,
            String title,
            String description,
            String address,
            BigDecimal lat,
            BigDecimal lon,
            BigDecimal pricePerPeriod,
            String primaryImageUrl,
            String mediaUrlsJson
    ) {
        RentalListing r = rentalListingRepository.findById(listingId).orElse(null);
        if (r == null || !ownerId.equals(r.getOwnerId())) {
            return Optional.empty();
        }
        if (title != null && !title.trim().isEmpty()) {
            r.setTitle(title.trim());
        }
        if (description != null) {
            r.setDescription(description);
        }
        if (address != null) {
            String a = address.trim();
            r.setAddress(a.isEmpty() ? null : a);
        }
        if (lat != null && lon != null) {
            GeocodeService.LatLon pin = geocodeService.resolveForListing(r.getAddress(), lat, lon);
            r.setLatitude(pin.lat());
            r.setLongitude(pin.lon());
        } else if (address != null && geocodeService.addressLooksLikeBuilding(r.getAddress())) {
            geocodeService.forward(r.getAddress().trim()).ifPresent(pin -> {
                r.setLatitude(pin.lat());
                r.setLongitude(pin.lon());
            });
        }
        if (pricePerPeriod != null) {
            r.setPricePerPeriod(pricePerPeriod);
        }
        if (primaryImageUrl != null) {
            r.setPrimaryImageUrl(primaryImageUrl);
        }
        if (mediaUrlsJson != null) {
            r.setMediaUrlsJson(mediaUrlsJson);
        }
        return Optional.of(rentalListingRepository.save(r));
    }

    /**
     * Разовая/админская починка: пересчитать координаты аренд по тексту address (если есть номер дома).
     */
    @Transactional
    public int repairRentalCoordinatesFromAddress() {
        int n = 0;
        for (RentalListing r : rentalListingRepository.findAll()) {
            if (r == null || !geocodeService.addressLooksLikeBuilding(r.getAddress())) {
                continue;
            }
            Optional<GeocodeService.LatLon> hit = geocodeService.forward(r.getAddress().trim());
            if (hit.isEmpty()) {
                continue;
            }
            GeocodeService.LatLon pin = hit.get();
            if (r.getLatitude() != null
                    && r.getLongitude() != null
                    && r.getLatitude().subtract(pin.lat()).abs().compareTo(new BigDecimal("0.00001")) < 0
                    && r.getLongitude().subtract(pin.lon()).abs().compareTo(new BigDecimal("0.00001")) < 0) {
                continue;
            }
            r.setLatitude(pin.lat());
            r.setLongitude(pin.lon());
            rentalListingRepository.save(r);
            n++;
        }
        return n;
    }

    public Optional<TaskListing> getTask(UUID id) {
        return taskListingRepository.findById(id);
    }

    /**
     * Откликнувшийся исполнитель, которого не выбрали: есть чат по объявлению, а сделка с другим executor_id.
     */
    public boolean isResponderNotChosenForTaskListing(UUID taskListingId, UUID responderId) {
        if (responderId == null) {
            return false;
        }
        if (dealChatRepository.findByTaskListingIdAndResponderId(taskListingId, responderId).isEmpty()) {
            return false;
        }
        return dealRepository.findByTaskListingId(taskListingId).stream()
                .filter(d -> "task".equals(d.getDealType()))
                .filter(d -> d.getExecutorId() != null)
                .anyMatch(d -> !d.getExecutorId().equals(responderId));
    }

    /**
     * Публичная карточка: архивные — заказчику и откликнувшимся, которых не выбрали (видят итог в «Завершённых»).
     * Если сделка по заданию уже завершена — заказчик, исполнитель по сделке и невыбранные откликнувшиеся.
     */
    public Optional<TaskListing> getTaskForViewer(UUID id, UUID viewerId) {
        Optional<TaskListing> opt = taskListingRepository.findById(id);
        if (opt.isEmpty()) return Optional.empty();
        TaskListing t = opt.get();
        if (!isModerationVisibleForTask(t, viewerId)) {
            return Optional.empty();
        }
        if ("archived".equals(t.getListingStatus())) {
            if (viewerId != null && viewerId.equals(t.getCustomerId())) {
                return Optional.of(t);
            }
            if (viewerId != null) {
                boolean executorWasOnDeal = dealRepository.findByTaskListingId(id).stream()
                        .filter(d -> "task".equals(d.getDealType()))
                        .anyMatch(d -> viewerId.equals(d.getExecutorId()));
                if (executorWasOnDeal) {
                    return Optional.of(t);
                }
            }
            if (viewerId != null && isResponderNotChosenForTaskListing(id, viewerId)) {
                return Optional.of(t);
            }
            return Optional.empty();
        }
        String ls = t.getListingStatus() != null ? t.getListingStatus() : "";
        boolean recruitingAgain = "open".equals(ls) || "pending_selection".equals(ls);
        if (!recruitingAgain && dealRepository.existsByTaskListingIdAndStatusIn(id, List.of("completed"))) {
            if (viewerId == null) {
                return Optional.empty();
            }
            if (viewerId.equals(t.getCustomerId())) {
                return Optional.of(t);
            }
            boolean executorOnCompleted = dealRepository.findByTaskListingId(id).stream()
                    .anyMatch(d -> "completed".equals(d.getStatus()) && viewerId.equals(d.getExecutorId()));
            if (executorOnCompleted) {
                return Optional.of(t);
            }
            if (isResponderNotChosenForTaskListing(id, viewerId)) {
                return Optional.of(t);
            }
            return Optional.empty();
        }
        /** Задание с выбранным исполнителем (listing_status = active): не показываем посторонним. */
        if ("active".equals(t.getListingStatus())) {
            boolean openDeal = dealRepository.existsByTaskListingIdAndStatusIn(id,
                    List.of("draft", "active", "pending_confirmation", "pending_payment", "pending_escrow"));
            if (openDeal) {
                if (viewerId == null) {
                    return Optional.empty();
                }
                if (viewerId.equals(t.getCustomerId())) {
                    return Optional.of(t);
                }
                boolean isExecutorOnDeal = dealRepository.findByTaskListingId(id).stream()
                        .filter(d -> "task".equals(d.getDealType()))
                        .anyMatch(d -> viewerId.equals(d.getExecutorId())
                                && List.of("draft", "active", "pending_confirmation", "pending_payment", "pending_escrow").contains(d.getStatus()));
                if (isExecutorOnDeal) {
                    return Optional.of(t);
                }
                if (dealChatRepository.findByTaskListingIdAndResponderId(id, viewerId).isPresent()) {
                    return Optional.of(t);
                }
                return Optional.empty();
            }
        }
        return Optional.of(t);
    }

    /**
     * Удаление объявления: нет блокирующих сделок и незакрытых финансовых обязательств
     * (в т.ч. guaranteed / dispute / authorized|held escrow / живой piggy).
     * Archive сам не инициирует finance close (releaseTaskListingHold не вызывается).
     */
    @Transactional
    public boolean archiveTaskListingByOwner(UUID listingId, UUID ownerId) {
        TaskListing t = taskListingRepository.findById(listingId).orElse(null);
        if (t == null || !ownerId.equals(t.getCustomerId())) return false;
        if ("archived".equals(t.getListingStatus())) return false;
        if (escrowPaymentService.taskListingHasOpenFinancialObligation(listingId)) {
            return false;
        }
        boolean completedDeal = dealRepository.existsByTaskListingIdAndStatusIn(listingId,
                List.of("completed"));
        t.setListingStatus("archived");
        t.setArchivedReason(completedDeal ? "completed" : "cancelled");
        taskListingRepository.save(t);
        return true;
    }

    /**
     * Убрать завершённое объявление из списка заказчика (карточка скрыта, данные для аналитики сохраняются).
     */
    @Transactional
    public boolean hideArchivedTaskListingFromOwner(UUID listingId, UUID ownerId) {
        TaskListing t = taskListingRepository.findById(listingId).orElse(null);
        if (t == null || !ownerId.equals(t.getCustomerId())) {
            return false;
        }
        if (!"archived".equals(t.getListingStatus())) {
            return false;
        }
        if (t.isHiddenFromOwnerList()) {
            return true;
        }
        t.setHiddenFromOwnerList(true);
        taskListingRepository.save(t);
        return true;
    }

    /**
     * Удаление с публикации или скрытие завершённого объявления у заказчика.
     * Повторный вызов из «Удалённых» (уже hidden) — окончательно убирает карточку из БД.
     */
    @Transactional
    public boolean deleteOrHideTaskListingForOwner(UUID listingId, UUID ownerId) {
        TaskListing t = taskListingRepository.findById(listingId).orElse(null);
        if (t == null || !ownerId.equals(t.getCustomerId())) {
            return false;
        }
        if ("archived".equals(t.getListingStatus()) && t.isHiddenFromOwnerList()) {
            // Уже в «Удалённых» — убрать из корзины без hard-delete (сделки/эскроу остаются).
            markTaskDealsHiddenForOwner(listingId, ownerId);
            t.setArchivedReason("purged");
            taskListingRepository.save(t);
            return true;
        }
        if ("archived".equals(t.getListingStatus())) {
            markTaskDealsHiddenForOwner(listingId, ownerId);
            return hideArchivedTaskListingFromOwner(listingId, ownerId);
        }
        if (!archiveTaskListingByOwner(listingId, ownerId)) {
            return false;
        }
        markTaskDealsHiddenForOwner(listingId, ownerId);
        return hideArchivedTaskListingFromOwner(listingId, ownerId);
    }

    private void markTaskDealsHiddenForOwner(UUID listingId, UUID ownerId) {
        for (Deal d : dealRepository.findByTaskListingId(listingId)) {
            if (ownerId.equals(d.getCustomerId())
                    && ("completed".equals(d.getStatus()) || d.getCompletedAt() != null
                    || "cancelled".equals(d.getStatus()))) {
                d.setHiddenFromLandlordList(true);
                dealRepository.save(d);
            }
        }
    }

    /**
     * Редактирование задания заказчиком.
     *
     * Важно: изменение reward_amount влияет на заморозку; для MVP разрешаем менять сумму
     * только если нет незавершённых сделок. При увеличении — пытаемся дозаморозить разницу,
     * при уменьшении — размораживаем разницу.
     */
    @Transactional
    public Optional<TaskListing> updateTaskListingByOwner(
            UUID listingId,
            UUID ownerId,
            String description,
            BigDecimal lat,
            BigDecimal lon,
            BigDecimal rewardAmount,
            Boolean childFriendly,
            Short minAge,
            boolean dueAtProvided,
            Instant dueAt,
            String primaryImageUrl,
            String mediaUrlsJson
    ) {
        TaskListing t = taskListingRepository.findById(listingId).orElse(null);
        if (t == null || !ownerId.equals(t.getCustomerId())) {
            return Optional.empty();
        }

        // Если уже есть незавершённая сделка — правки ограничиваем.
        boolean blocked = dealRepository.existsByTaskListingIdAndStatusIn(listingId,
                List.of("draft", "active", "guaranteed", "pending_confirmation", "pending_payment", "pending_escrow"));
        if (blocked) {
            return Optional.empty();
        }

        if (description != null) {
            t.setDescription(description);
        }
        if (lat != null && lon != null) {
            t.setLatitude(lat);
            t.setLongitude(lon);
        }
        if (childFriendly != null) {
            t.setChildFriendly(childFriendly);
        }
        if (minAge != null) {
            t.setMinAge(minAge);
        }
        if (dueAtProvided) {
            t.setDueAt(dueAt);
        }
        if (primaryImageUrl != null) {
            t.setPrimaryImageUrl(primaryImageUrl);
        }
        if (mediaUrlsJson != null) {
            t.setMediaUrlsJson(mediaUrlsJson);
        }

        if (rewardAmount != null) {
            BigDecimal next = rewardAmount.setScale(2, RoundingMode.HALF_UP);
            if (next.compareTo(BigDecimal.ZERO) <= 0) {
                return Optional.empty();
            }
            BigDecimal prev = t.getRewardAmount() != null ? t.getRewardAmount().setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
            // Изменение суммы требовало legacy Wallet freeze/unfreeze — отключено.
            // Менять вознаграждение после публикации нельзя: нужна новая публикация через Кубышку.
            if (next.compareTo(prev) != 0) {
                return Optional.empty();
            }
            t.setRewardAmount(next);
        }

        return Optional.of(taskListingRepository.save(t));
    }

    /**
     * Позиции заморозки для кошелька: открытые задания заказчика с замороженным вознаграждением.
     */
    public List<java.util.Map<String, Object>> frozenHoldsForCustomer(UUID customerId) {
        return taskListingRepository.findByCustomerId(customerId).stream()
                .filter(t -> {
                    String st = t.getListingStatus() != null ? t.getListingStatus() : "open";
                    return ("open".equals(st) || "pending_selection".equals(st) || "active".equals(st))
                            && t.getRewardAmount() != null
                            && t.getRewardAmount().compareTo(BigDecimal.ZERO) > 0;
                })
                .map(t -> {
                    java.util.Map<String, Object> m = new java.util.HashMap<>();
                    m.put("kind", "task_escrow");
                    m.put("task_listing_id", t.getId().toString());
                    m.put("amount_rub", t.getRewardAmount().setScale(2, RoundingMode.HALF_UP).toPlainString());
                    m.put("title", taskListingDisplayTitle(t.getDescription()));
                    return m;
                })
                .toList();
    }

    /** Только название объявления из шапки description (без режима, города и адреса). */
    private static String taskListingDisplayTitle(String description) {
        if (description == null || description.isBlank()) {
            return "Задание";
        }
        for (String line : description.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.regionMatches(true, 0, "Название:", 0, "Название:".length())) {
                String name = trimmed.substring("Название:".length()).trim();
                return name.isEmpty() ? "Задание" : name;
            }
        }
        int nl = description.indexOf('\n');
        String first = (nl > 0 ? description.substring(0, nl) : description).trim();
        return first.isEmpty() ? "Задание" : first;
    }

    private boolean isModerationVisibleForRental(RentalListing r, UUID viewerId) {
        String ms = r.getModerationStatus() != null ? r.getModerationStatus() : "approved";
        if ("approved".equals(ms)) {
            return true;
        }
        if (viewerId != null && viewerId.equals(r.getOwnerId())) {
            return true;
        }
        if (viewerId != null && dealRepository.isUserInRentalDeal(r.getId(), viewerId)) {
            return true;
        }
        return false;
    }

    private boolean isModerationVisibleForTask(TaskListing t, UUID viewerId) {
        String ms = t.getModerationStatus() != null ? t.getModerationStatus() : "approved";
        if ("approved".equals(ms)) {
            return true;
        }
        if (viewerId != null && viewerId.equals(t.getCustomerId())) {
            return true;
        }
        if (viewerId != null) {
            boolean onDeal = dealRepository.findByTaskListingId(t.getId()).stream()
                    .anyMatch(d -> viewerId.equals(d.getCustomerId())
                            || viewerId.equals(d.getExecutorId())
                            || viewerId.equals(d.getTenantId())
                            || viewerId.equals(d.getLandlordId()));
            if (onDeal) {
                return true;
            }
            if (dealChatRepository.findByTaskListingIdAndResponderId(t.getId(), viewerId).isPresent()) {
                return true;
            }
        }
        return false;
    }
}
