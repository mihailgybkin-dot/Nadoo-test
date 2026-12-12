package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.UserDisciplineEvent;
import com.solvehelp.platform.domain.UserDisciplineState;
import com.solvehelp.platform.repository.UserDisciplineEventRepository;
import com.solvehelp.platform.repository.UserDisciplineStateRepository;
import com.solvehelp.platform.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Две независимые шкалы дисциплины (task / rental). Источник истины для блокировок.
 * Не выполняет финансовых операций.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DisciplineService {

    public static final ZoneId MOSCOW = ZoneId.of("Europe/Moscow");
    public static final int MONTH_LIMIT = 3;
    public static final int BLOCK_DAYS = 7;

    private static final DateTimeFormatter YM = DateTimeFormatter.ofPattern("yyyy-MM");

    private final UserDisciplineStateRepository stateRepository;
    private final UserDisciplineEventRepository eventRepository;
    private final UserRepository userRepository;
    private final Clock clock = Clock.systemUTC();

    public String currentMonthYm() {
        return LocalDate.now(clock.withZone(MOSCOW)).format(YM);
    }

    public static String familyKeyExecArrivalFault(UUID dealId) {
        return "task:exec_arrival_fault:" + dealId;
    }

    public static String familyKeyCustArrivalFault(UUID dealId) {
        return "task:cust_arrival_fault:" + dealId;
    }

    public static String familyKeyMismatch(UUID dealId) {
        return "task:mismatch_confirmed:" + dealId;
    }

    public static String familyKeyDepositDamage(UUID dealId) {
        return "rental:deposit_damage:" + dealId;
    }

    public static String familyKeyTenantCancelPenalty(UUID dealId) {
        return "rental:tenant_cancel_penalty:" + dealId;
    }

    public static String familyKeyTenantBookingNoshow(UUID dealId) {
        return "rental:tenant_booking_noshow:" + dealId;
    }

    @Transactional(readOnly = true)
    public boolean isBlocked(UUID userId, String scale) {
        if (userId == null || scale == null) {
            return false;
        }
        Instant now = Instant.now(clock);
        return stateRepository.findByUserIdAndScale(userId, scale)
                .map(s -> s.getBlockedUntil() != null && s.getBlockedUntil().isAfter(now))
                .orElse(false);
    }

    @Transactional(readOnly = true)
    public Optional<Instant> blockedUntil(UUID userId, String scale) {
        if (userId == null || scale == null) {
            return Optional.empty();
        }
        Instant now = Instant.now(clock);
        return stateRepository.findByUserIdAndScale(userId, scale)
                .map(UserDisciplineState::getBlockedUntil)
                .filter(u -> u != null && u.isAfter(now));
    }

    /**
     * Сообщение для API при блокировке шкалы заданий (замена legacy taskSelectionBlockReason).
     */
    @Transactional(readOnly = true)
    public Optional<String> taskBlockReason(UUID userId) {
        return blockedUntil(userId, UserDisciplineState.SCALE_TASK)
                .map(until -> "Временно нельзя размещать и принимать задания: ограничения дисциплины до "
                        + until.atZone(MOSCOW).toLocalDateTime());
    }

    /** Сообщение для API при блокировке шкалы аренды. */
    @Transactional(readOnly = true)
    public Optional<String> rentalBlockReason(UUID userId) {
        return blockedUntil(userId, UserDisciplineState.SCALE_RENTAL)
                .map(until -> "Временно нельзя публиковать объявления и бронировать аренду: ограничения дисциплины до "
                        + until.atZone(MOSCOW).toLocalDateTime());
    }

    public static final String ERR_DISCIPLINE_BLOCKED = "discipline_blocked";

    @Transactional(readOnly = true)
    public Map<String, Object> snapshotForUser(UUID userId) {
        Map<String, Object> out = new HashMap<>();
        out.put("task", scaleSnapshot(userId, UserDisciplineState.SCALE_TASK));
        out.put("rental", scaleSnapshot(userId, UserDisciplineState.SCALE_RENTAL));
        return out;
    }

    private Map<String, Object> scaleSnapshot(UUID userId, String scale) {
        String ym = currentMonthYm();
        UserDisciplineState s = stateRepository.findByUserIdAndScale(userId, scale).orElse(null);
        int count = 0;
        Instant blocked = null;
        String monthYm = ym;
        if (s != null) {
            monthYm = s.getMonthYm() != null ? s.getMonthYm() : ym;
            if (!ym.equals(monthYm)) {
                count = 0;
                monthYm = ym;
            } else {
                count = s.getMonthCount();
            }
            Instant now = Instant.now(clock);
            if (s.getBlockedUntil() != null && s.getBlockedUntil().isAfter(now)) {
                blocked = s.getBlockedUntil();
            }
        }
        Map<String, Object> m = new HashMap<>();
        m.put("month_ym", monthYm);
        m.put("month_count", count);
        m.put("month_limit", MONTH_LIMIT);
        m.put("blocked_until", blocked != null ? blocked.toString() : "");
        m.put("blocked", blocked != null);
        return m;
    }

    @Transactional(readOnly = true)
    public List<UserDisciplineEvent> events(UUID userId, String scale) {
        return eventRepository.findByUserIdAndScaleOrderByCreatedAtDesc(userId, scale);
    }

    /**
     * Подтверждённое нарушение (task или rental). Rental: deposit_damage_confirmed после удержания из залога / cash confirm.
     */
    @Transactional
    public Optional<UserDisciplineEvent> recordConfirmedStrike(
            UUID userId,
            String scale,
            String role,
            String reasonCode,
            String familyKey,
            UUID dealId,
            UUID listingId,
            UUID actorUserId,
            String comment,
            String idempotencyKey) {
        if (userId == null || scale == null || reasonCode == null || idempotencyKey == null || idempotencyKey.isBlank()) {
            return Optional.empty();
        }
        Optional<UserDisciplineEvent> existing = eventRepository.findByIdempotencyKey(idempotencyKey.trim());
        if (existing.isPresent()) {
            return existing;
        }
        if (familyKey != null && !familyKey.isBlank()) {
            Optional<UserDisciplineEvent> fam = eventRepository
                    .findByUserIdAndScaleAndFamilyKeyAndStatusAndEventType(
                            userId, scale, familyKey, UserDisciplineEvent.STATUS_CONFIRMED,
                            UserDisciplineEvent.TYPE_STRIKE);
            if (fam.isPresent()) {
                return fam;
            }
        }

        Instant now = Instant.now(clock);
        String ym = currentMonthYm();
        UserDisciplineState state = lockOrCreateState(userId, scale, ym, now);
        rollMonthIfNeeded(state, ym, now);

        UserDisciplineEvent strike = UserDisciplineEvent.builder()
                .userId(userId)
                .scale(scale)
                .role(role != null ? role : "")
                .eventType(UserDisciplineEvent.TYPE_STRIKE)
                .reasonCode(reasonCode)
                .familyKey(familyKey)
                .dealId(dealId)
                .listingId(listingId)
                .status(UserDisciplineEvent.STATUS_CONFIRMED)
                .actorUserId(actorUserId)
                .monthYm(ym)
                .idempotencyKey(idempotencyKey.trim())
                .comment(comment)
                .createdAt(now)
                .build();
        try {
            strike = eventRepository.saveAndFlush(strike);
        } catch (DataIntegrityViolationException e) {
            // Unique conflict on idempotency_key or family_key — return winner, do not bump counters.
            return findExistingStrikeAfterConflict(userId, scale, familyKey, idempotencyKey.trim());
        }

        int next = state.getMonthCount() + 1;
        state.setMonthCount(next);
        state.setUpdatedAt(now);

        if (next >= MONTH_LIMIT) {
            Instant blockTo = now.plus(BLOCK_DAYS, ChronoUnit.DAYS);
            boolean extending = state.getBlockedUntil() != null && state.getBlockedUntil().isAfter(now);
            state.setBlockedUntil(blockTo);
            UserDisciplineEvent blockEv = UserDisciplineEvent.builder()
                    .userId(userId)
                    .scale(scale)
                    .role(role != null ? role : "")
                    .eventType(extending ? UserDisciplineEvent.TYPE_BLOCK_EXTEND : UserDisciplineEvent.TYPE_BLOCK_OPEN)
                    .reasonCode(reasonCode)
                    .familyKey(familyKey)
                    .dealId(dealId)
                    .listingId(listingId)
                    .status(UserDisciplineEvent.STATUS_CONFIRMED)
                    .actorUserId(actorUserId)
                    .blockFrom(now)
                    .blockTo(blockTo)
                    .monthYm(ym)
                    .idempotencyKey(idempotencyKey.trim() + ":block:" + next)
                    .comment(comment)
                    .createdAt(now)
                    .build();
            try {
                eventRepository.save(blockEv);
            } catch (DataIntegrityViolationException ignored) {
                // idempotent block event
            }
        }
        stateRepository.save(state);
        // Legacy fields: do not OR for gates; keep in sync for dual-read observability only when blocked.
        if (UserDisciplineState.SCALE_TASK.equals(scale) && state.getBlockedUntil() != null) {
            userRepository.findById(userId).ifPresent(u -> {
                u.setTaskAcceptBlockedUntil(state.getBlockedUntil());
                userRepository.save(u);
            });
        }
        log.info("discipline strike user={} scale={} reason={} count={} blockedUntil={}",
                userId, scale, reasonCode, state.getMonthCount(), state.getBlockedUntil());
        return Optional.of(strike);
    }

    @Transactional
    public Optional<UserDisciplineEvent> overturnStrike(UUID eventId, UUID actorAdminId, String comment) {
        if (eventId == null || actorAdminId == null) {
            return Optional.empty();
        }
        UserDisciplineEvent ev = eventRepository.findById(eventId).orElse(null);
        if (ev == null || !UserDisciplineEvent.TYPE_STRIKE.equals(ev.getEventType())) {
            return Optional.empty();
        }
        if (UserDisciplineEvent.STATUS_OVERTURNED.equals(ev.getStatus())) {
            return Optional.of(ev);
        }
        Instant now = Instant.now(clock);
        String ym = currentMonthYm();
        UserDisciplineState state = lockOrCreateState(ev.getUserId(), ev.getScale(), ym, now);
        rollMonthIfNeeded(state, ym, now);

        Instant originalBlockedUntil = state.getBlockedUntil();

        ev.setStatus(UserDisciplineEvent.STATUS_OVERTURNED);
        ev.setOverturnedAt(now);
        ev.setOverturnedBy(actorAdminId);
        eventRepository.save(ev);

        // Источник истины для счётчика — confirmed strikes текущего месяца (МСК).
        long confirmedThisMonth = eventRepository.countByUserIdAndScaleAndMonthYmAndEventTypeAndStatus(
                ev.getUserId(), ev.getScale(), ym,
                UserDisciplineEvent.TYPE_STRIKE, UserDisciplineEvent.STATUS_CONFIRMED);
        state.setMonthCount((int) Math.min(confirmedThisMonth, Integer.MAX_VALUE));

        // Overturn никогда не продлевает блок. Действующий blocked_until сохраняем до исходного срока.
        if (originalBlockedUntil != null && originalBlockedUntil.isAfter(now)) {
            state.setBlockedUntil(originalBlockedUntil);
        } else {
            state.setBlockedUntil(null);
            if (UserDisciplineState.SCALE_TASK.equals(ev.getScale())) {
                userRepository.findById(ev.getUserId()).ifPresent(u -> {
                    u.setTaskAcceptBlockedUntil(null);
                    userRepository.save(u);
                });
            }
        }
        state.setUpdatedAt(now);
        stateRepository.save(state);

        String overturnKey = "overturn:" + ev.getId();
        UserDisciplineEvent overturn = UserDisciplineEvent.builder()
                .userId(ev.getUserId())
                .scale(ev.getScale())
                .role(ev.getRole())
                .eventType(UserDisciplineEvent.TYPE_OVERTURN)
                .reasonCode(ev.getReasonCode())
                .familyKey(ev.getFamilyKey())
                .dealId(ev.getDealId())
                .listingId(ev.getListingId())
                .status(UserDisciplineEvent.STATUS_CONFIRMED)
                .actorUserId(actorAdminId)
                .monthYm(ym)
                .idempotencyKey(overturnKey)
                .comment(comment)
                .createdAt(now)
                .overturnOfEventId(ev.getId())
                .build();
        try {
            return Optional.of(eventRepository.save(overturn));
        } catch (DataIntegrityViolationException e) {
            return eventRepository.findByIdempotencyKey(overturnKey);
        }
    }

    /**
     * После unique-конфликта: сначала idempotency_key, затем family (confirmed strike).
     */
    private Optional<UserDisciplineEvent> findExistingStrikeAfterConflict(
            UUID userId, String scale, String familyKey, String idempotencyKey) {
        Optional<UserDisciplineEvent> byKey = eventRepository.findByIdempotencyKey(idempotencyKey);
        if (byKey.isPresent()) {
            return byKey;
        }
        if (familyKey != null && !familyKey.isBlank()) {
            return eventRepository.findByUserIdAndScaleAndFamilyKeyAndStatusAndEventType(
                    userId, scale, familyKey,
                    UserDisciplineEvent.STATUS_CONFIRMED, UserDisciplineEvent.TYPE_STRIKE);
        }
        return Optional.empty();
    }

    private UserDisciplineState lockOrCreateState(UUID userId, String scale, String ym, Instant now) {
        Optional<UserDisciplineState> locked = stateRepository.findByUserIdAndScaleForUpdate(userId, scale);
        if (locked.isPresent()) {
            return locked.get();
        }
        UserDisciplineState created = UserDisciplineState.builder()
                .userId(userId)
                .scale(scale)
                .monthYm(ym)
                .monthCount(0)
                .updatedAt(now)
                .build();
        try {
            return stateRepository.saveAndFlush(created);
        } catch (DataIntegrityViolationException e) {
            return stateRepository.findByUserIdAndScaleForUpdate(userId, scale)
                    .orElseThrow(() -> e);
        }
    }

    private void rollMonthIfNeeded(UserDisciplineState state, String ym, Instant now) {
        if (state.getMonthYm() == null || !ym.equals(state.getMonthYm())) {
            state.setMonthYm(ym);
            state.setMonthCount(0);
            state.setUpdatedAt(now);
            // blocked_until intentionally preserved
        }
    }
}
