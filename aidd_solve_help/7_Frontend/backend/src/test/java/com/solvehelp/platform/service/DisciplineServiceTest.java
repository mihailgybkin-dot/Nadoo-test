package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.domain.UserDisciplineEvent;
import com.solvehelp.platform.domain.UserDisciplineState;
import com.solvehelp.platform.repository.UserDisciplineEventRepository;
import com.solvehelp.platform.repository.UserDisciplineStateRepository;
import com.solvehelp.platform.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DisciplineServiceTest {

    @Mock UserDisciplineStateRepository stateRepository;
    @Mock UserDisciplineEventRepository eventRepository;
    @Mock UserRepository userRepository;
    @InjectMocks DisciplineService service;

    private UUID userId;
    private UUID dealId;
    private UUID adminId;
    private Instant fixedNow;

    @BeforeEach
    void setUp() {
        userId = UUID.randomUUID();
        dealId = UUID.randomUUID();
        adminId = UUID.randomUUID();
        fixedNow = Instant.parse("2026-03-15T12:00:00Z");
        ReflectionTestUtils.setField(service, "clock", Clock.fixed(fixedNow, ZoneOffset.UTC));
    }

    @Test
    void recordStrike_idempotentByKey() {
        UserDisciplineEvent existing = UserDisciplineEvent.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .scale(UserDisciplineState.SCALE_TASK)
                .idempotencyKey("k1")
                .status(UserDisciplineEvent.STATUS_CONFIRMED)
                .eventType(UserDisciplineEvent.TYPE_STRIKE)
                .build();
        when(eventRepository.findByIdempotencyKey("k1")).thenReturn(Optional.of(existing));

        Optional<UserDisciplineEvent> out = service.recordConfirmedStrike(
                userId, UserDisciplineState.SCALE_TASK, UserDisciplineEvent.ROLE_EXECUTOR,
                UserDisciplineEvent.REASON_EXEC_NOSHOW_CONFIRMED,
                DisciplineService.familyKeyExecArrivalFault(dealId),
                dealId, null, adminId, "noshow", "k1");

        assertTrue(out.isPresent());
        assertEquals(existing.getId(), out.get().getId());
        verify(stateRepository, never()).save(any());
    }

    @Test
    void recordStrike_familyDedup() {
        String family = DisciplineService.familyKeyExecArrivalFault(dealId);
        UserDisciplineEvent fam = UserDisciplineEvent.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .familyKey(family)
                .status(UserDisciplineEvent.STATUS_CONFIRMED)
                .eventType(UserDisciplineEvent.TYPE_STRIKE)
                .build();
        when(eventRepository.findByIdempotencyKey("k2")).thenReturn(Optional.empty());
        when(eventRepository.findByUserIdAndScaleAndFamilyKeyAndStatusAndEventType(
                userId, UserDisciplineState.SCALE_TASK, family,
                UserDisciplineEvent.STATUS_CONFIRMED, UserDisciplineEvent.TYPE_STRIKE))
                .thenReturn(Optional.of(fam));

        Optional<UserDisciplineEvent> out = service.recordConfirmedStrike(
                userId, UserDisciplineState.SCALE_TASK, UserDisciplineEvent.ROLE_EXECUTOR,
                UserDisciplineEvent.REASON_EXEC_CANCEL_AFTER_TRAVEL,
                family, dealId, null, adminId, "cancel", "k2");

        assertEquals(fam.getId(), out.orElseThrow().getId());
        verify(eventRepository, never()).saveAndFlush(any());
    }

    @Test
    void thirdStrike_opensSevenDayBlock() {
        when(eventRepository.findByIdempotencyKey(anyString())).thenReturn(Optional.empty());
        when(eventRepository.findByUserIdAndScaleAndFamilyKeyAndStatusAndEventType(
                any(), any(), any(), any(), any())).thenReturn(Optional.empty());

        UserDisciplineState state = UserDisciplineState.builder()
                .userId(userId)
                .scale(UserDisciplineState.SCALE_TASK)
                .monthYm("2026-03")
                .monthCount(2)
                .updatedAt(fixedNow.minusSeconds(60))
                .build();
        when(stateRepository.findByUserIdAndScaleForUpdate(userId, UserDisciplineState.SCALE_TASK))
                .thenReturn(Optional.of(state));
        when(eventRepository.saveAndFlush(any())).thenAnswer(inv -> {
            UserDisciplineEvent e = inv.getArgument(0);
            if (e.getId() == null) e.setId(UUID.randomUUID());
            return e;
        });
        when(eventRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(stateRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(userRepository.findById(userId)).thenReturn(Optional.of(User.builder().id(userId).build()));

        Optional<UserDisciplineEvent> out = service.recordConfirmedStrike(
                userId, UserDisciplineState.SCALE_TASK, UserDisciplineEvent.ROLE_EXECUTOR,
                UserDisciplineEvent.REASON_EXEC_NOSHOW_CONFIRMED,
                DisciplineService.familyKeyExecArrivalFault(dealId),
                dealId, null, adminId, "third", "idem-3");

        assertTrue(out.isPresent());
        assertEquals(3, state.getMonthCount());
        assertNotNull(state.getBlockedUntil());
        assertEquals(fixedNow.plus(7, ChronoUnit.DAYS), state.getBlockedUntil());
        verify(eventRepository).save(argThat(e ->
                UserDisciplineEvent.TYPE_BLOCK_OPEN.equals(e.getEventType())));
    }

    @Test
    void fourthStrike_sameMonth_reblocksSevenDays() {
        when(eventRepository.findByIdempotencyKey(anyString())).thenReturn(Optional.empty());
        when(eventRepository.findByUserIdAndScaleAndFamilyKeyAndStatusAndEventType(
                any(), any(), any(), any(), any())).thenReturn(Optional.empty());

        Instant oldBlock = fixedNow.plus(2, ChronoUnit.DAYS);
        UserDisciplineState state = UserDisciplineState.builder()
                .userId(userId)
                .scale(UserDisciplineState.SCALE_TASK)
                .monthYm("2026-03")
                .monthCount(3)
                .blockedUntil(oldBlock)
                .updatedAt(fixedNow.minusSeconds(60))
                .build();
        when(stateRepository.findByUserIdAndScaleForUpdate(userId, UserDisciplineState.SCALE_TASK))
                .thenReturn(Optional.of(state));
        when(eventRepository.saveAndFlush(any())).thenAnswer(inv -> {
            UserDisciplineEvent e = inv.getArgument(0);
            e.setId(UUID.randomUUID());
            return e;
        });
        when(eventRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(stateRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(userRepository.findById(userId)).thenReturn(Optional.of(User.builder().id(userId).build()));

        service.recordConfirmedStrike(
                userId, UserDisciplineState.SCALE_TASK, UserDisciplineEvent.ROLE_EXECUTOR,
                UserDisciplineEvent.REASON_EXEC_NOSHOW_CONFIRMED,
                DisciplineService.familyKeyExecArrivalFault(UUID.randomUUID()),
                dealId, null, adminId, "fourth", "idem-4");

        assertEquals(4, state.getMonthCount());
        assertEquals(fixedNow.plus(7, ChronoUnit.DAYS), state.getBlockedUntil());
        verify(eventRepository).save(argThat(e ->
                UserDisciplineEvent.TYPE_BLOCK_EXTEND.equals(e.getEventType())));
    }

    @Test
    void monthRoll_resetsCount_keepsActiveBlock() {
        when(eventRepository.findByIdempotencyKey(anyString())).thenReturn(Optional.empty());
        when(eventRepository.findByUserIdAndScaleAndFamilyKeyAndStatusAndEventType(
                any(), any(), any(), any(), any())).thenReturn(Optional.empty());

        Instant block = fixedNow.plus(3, ChronoUnit.DAYS);
        UserDisciplineState state = UserDisciplineState.builder()
                .userId(userId)
                .scale(UserDisciplineState.SCALE_TASK)
                .monthYm("2026-02")
                .monthCount(3)
                .blockedUntil(block)
                .updatedAt(fixedNow.minusSeconds(3600))
                .build();
        when(stateRepository.findByUserIdAndScaleForUpdate(userId, UserDisciplineState.SCALE_TASK))
                .thenReturn(Optional.of(state));
        when(eventRepository.saveAndFlush(any())).thenAnswer(inv -> {
            UserDisciplineEvent e = inv.getArgument(0);
            e.setId(UUID.randomUUID());
            return e;
        });
        when(stateRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        service.recordConfirmedStrike(
                userId, UserDisciplineState.SCALE_TASK, UserDisciplineEvent.ROLE_EXECUTOR,
                UserDisciplineEvent.REASON_EXEC_NOSHOW_CONFIRMED,
                DisciplineService.familyKeyExecArrivalFault(dealId),
                dealId, null, adminId, "new-month", "idem-m");

        assertEquals("2026-03", state.getMonthYm());
        assertEquals(1, state.getMonthCount());
        assertEquals(block, state.getBlockedUntil());
        verify(eventRepository, never()).save(argThat(e ->
                e.getEventType() != null && e.getEventType().startsWith("block")));
    }

    @Test
    void thirdStrike_endOfMonth_thenMonthChange_keepsBlock_andOverturnOldKeepsOriginalUntil() {
        Instant endOfMarch = Instant.parse("2026-03-31T20:00:00Z"); // late March UTC → still March in Moscow
        ReflectionTestUtils.setField(service, "clock", Clock.fixed(endOfMarch, ZoneOffset.UTC));

        when(eventRepository.findByIdempotencyKey("idem-eom")).thenReturn(Optional.empty());
        when(eventRepository.findByUserIdAndScaleAndFamilyKeyAndStatusAndEventType(
                any(), any(), any(), any(), any())).thenReturn(Optional.empty());

        UserDisciplineState state = UserDisciplineState.builder()
                .userId(userId)
                .scale(UserDisciplineState.SCALE_TASK)
                .monthYm("2026-03")
                .monthCount(2)
                .updatedAt(endOfMarch.minusSeconds(60))
                .build();
        when(stateRepository.findByUserIdAndScaleForUpdate(userId, UserDisciplineState.SCALE_TASK))
                .thenReturn(Optional.of(state));
        when(eventRepository.saveAndFlush(any())).thenAnswer(inv -> {
            UserDisciplineEvent e = inv.getArgument(0);
            e.setId(UUID.randomUUID());
            return e;
        });
        when(eventRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(stateRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(userRepository.findById(userId)).thenReturn(Optional.of(User.builder().id(userId).build()));

        service.recordConfirmedStrike(
                userId, UserDisciplineState.SCALE_TASK, UserDisciplineEvent.ROLE_EXECUTOR,
                UserDisciplineEvent.REASON_EXEC_NOSHOW_CONFIRMED,
                DisciplineService.familyKeyExecArrivalFault(dealId),
                dealId, null, adminId, "eom", "idem-eom");

        Instant originalBlock = endOfMarch.plus(7, ChronoUnit.DAYS);
        assertEquals(3, state.getMonthCount());
        assertEquals(originalBlock, state.getBlockedUntil());

        // Month rolls while block still active
        Instant earlyApril = Instant.parse("2026-04-01T12:00:00Z");
        ReflectionTestUtils.setField(service, "clock", Clock.fixed(earlyApril, ZoneOffset.UTC));
        assertTrue(originalBlock.isAfter(earlyApril));

        UUID oldStrikeId = UUID.randomUUID();
        UserDisciplineEvent oldStrike = UserDisciplineEvent.builder()
                .id(oldStrikeId)
                .userId(userId)
                .scale(UserDisciplineState.SCALE_TASK)
                .eventType(UserDisciplineEvent.TYPE_STRIKE)
                .status(UserDisciplineEvent.STATUS_CONFIRMED)
                .reasonCode(UserDisciplineEvent.REASON_EXEC_NOSHOW_CONFIRMED)
                .monthYm("2026-03")
                .role(UserDisciplineEvent.ROLE_EXECUTOR)
                .build();
        when(eventRepository.findById(oldStrikeId)).thenReturn(Optional.of(oldStrike));
        // state still has March ym until roll inside overturn
        state.setMonthYm("2026-03");
        state.setMonthCount(3);
        state.setBlockedUntil(originalBlock);
        when(eventRepository.countByUserIdAndScaleAndMonthYmAndEventTypeAndStatus(
                userId, UserDisciplineState.SCALE_TASK, "2026-04",
                UserDisciplineEvent.TYPE_STRIKE, UserDisciplineEvent.STATUS_CONFIRMED))
                .thenReturn(0L);

        Optional<UserDisciplineEvent> overturn = service.overturnStrike(oldStrikeId, adminId, "tech");
        assertTrue(overturn.isPresent());
        assertEquals(UserDisciplineEvent.STATUS_OVERTURNED, oldStrike.getStatus());
        assertEquals("2026-04", state.getMonthYm());
        assertEquals(0, state.getMonthCount());
        assertEquals(originalBlock, state.getBlockedUntil());
        assertTrue(state.getBlockedUntil().isAfter(earlyApril));
    }

    @Test
    void overturn_preservesActiveBlock_evenWhenConfirmedBelowLimit() {
        UUID eventId = UUID.randomUUID();
        Instant originalBlock = fixedNow.plus(5, ChronoUnit.DAYS);
        UserDisciplineEvent strike = UserDisciplineEvent.builder()
                .id(eventId)
                .userId(userId)
                .scale(UserDisciplineState.SCALE_TASK)
                .eventType(UserDisciplineEvent.TYPE_STRIKE)
                .status(UserDisciplineEvent.STATUS_CONFIRMED)
                .reasonCode(UserDisciplineEvent.REASON_EXEC_NOSHOW_CONFIRMED)
                .monthYm("2026-03")
                .role(UserDisciplineEvent.ROLE_EXECUTOR)
                .build();
        when(eventRepository.findById(eventId)).thenReturn(Optional.of(strike));

        UserDisciplineState state = UserDisciplineState.builder()
                .userId(userId)
                .scale(UserDisciplineState.SCALE_TASK)
                .monthYm("2026-03")
                .monthCount(3)
                .blockedUntil(originalBlock)
                .updatedAt(fixedNow)
                .build();
        when(stateRepository.findByUserIdAndScaleForUpdate(userId, UserDisciplineState.SCALE_TASK))
                .thenReturn(Optional.of(state));
        when(eventRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(stateRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(eventRepository.countByUserIdAndScaleAndMonthYmAndEventTypeAndStatus(
                userId, UserDisciplineState.SCALE_TASK, "2026-03",
                UserDisciplineEvent.TYPE_STRIKE, UserDisciplineEvent.STATUS_CONFIRMED))
                .thenReturn(2L);

        Optional<UserDisciplineEvent> out = service.overturnStrike(eventId, adminId, "tech");
        assertTrue(out.isPresent());
        assertEquals(UserDisciplineEvent.STATUS_OVERTURNED, strike.getStatus());
        assertEquals(2, state.getMonthCount());
        assertEquals(originalBlock, state.getBlockedUntil());
        verify(userRepository, never()).findById(any());
    }

    @Test
    void overturn_whenBlockExpired_clearsStaleUntil_andSyncsMonthCount() {
        UUID eventId = UUID.randomUUID();
        Instant expired = fixedNow.minus(1, ChronoUnit.HOURS);
        UserDisciplineEvent strike = UserDisciplineEvent.builder()
                .id(eventId)
                .userId(userId)
                .scale(UserDisciplineState.SCALE_TASK)
                .eventType(UserDisciplineEvent.TYPE_STRIKE)
                .status(UserDisciplineEvent.STATUS_CONFIRMED)
                .reasonCode(UserDisciplineEvent.REASON_EXEC_NOSHOW_CONFIRMED)
                .monthYm("2026-03")
                .role(UserDisciplineEvent.ROLE_EXECUTOR)
                .build();
        when(eventRepository.findById(eventId)).thenReturn(Optional.of(strike));

        UserDisciplineState state = UserDisciplineState.builder()
                .userId(userId)
                .scale(UserDisciplineState.SCALE_TASK)
                .monthYm("2026-03")
                .monthCount(3)
                .blockedUntil(expired)
                .updatedAt(fixedNow)
                .build();
        when(stateRepository.findByUserIdAndScaleForUpdate(userId, UserDisciplineState.SCALE_TASK))
                .thenReturn(Optional.of(state));
        when(eventRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(stateRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(eventRepository.countByUserIdAndScaleAndMonthYmAndEventTypeAndStatus(
                userId, UserDisciplineState.SCALE_TASK, "2026-03",
                UserDisciplineEvent.TYPE_STRIKE, UserDisciplineEvent.STATUS_CONFIRMED))
                .thenReturn(2L);
        when(userRepository.findById(userId)).thenReturn(Optional.of(User.builder().id(userId).build()));

        service.overturnStrike(eventId, adminId, "tech");
        assertEquals(2, state.getMonthCount());
        assertNull(state.getBlockedUntil());
    }

    @Test
    void raceOnIdempotency_returnsExisting() {
        UserDisciplineEvent existing = UserDisciplineEvent.builder().id(UUID.randomUUID()).build();
        when(eventRepository.findByIdempotencyKey("race"))
                .thenReturn(Optional.empty(), Optional.of(existing));
        when(eventRepository.findByUserIdAndScaleAndFamilyKeyAndStatusAndEventType(
                any(), any(), any(), any(), any())).thenReturn(Optional.empty());
        when(stateRepository.findByUserIdAndScaleForUpdate(any(), any())).thenReturn(Optional.of(
                UserDisciplineState.builder()
                        .userId(userId).scale(UserDisciplineState.SCALE_TASK)
                        .monthYm("2026-03").monthCount(0).updatedAt(fixedNow).build()));
        when(eventRepository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("dup"));

        Optional<UserDisciplineEvent> out = service.recordConfirmedStrike(
                userId, UserDisciplineState.SCALE_TASK, UserDisciplineEvent.ROLE_EXECUTOR,
                UserDisciplineEvent.REASON_EXEC_NOSHOW_CONFIRMED,
                DisciplineService.familyKeyExecArrivalFault(dealId),
                dealId, null, adminId, "race", "race");
        assertEquals(existing.getId(), out.orElseThrow().getId());
        verify(stateRepository, never()).save(any());
    }

    @Test
    void raceOnFamilyUnique_returnsExistingByFamily_notOnlyIdempotency() {
        String family = DisciplineService.familyKeyExecArrivalFault(dealId);
        UserDisciplineEvent winner = UserDisciplineEvent.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .scale(UserDisciplineState.SCALE_TASK)
                .familyKey(family)
                .idempotencyKey("other-key")
                .status(UserDisciplineEvent.STATUS_CONFIRMED)
                .eventType(UserDisciplineEvent.TYPE_STRIKE)
                .build();
        when(eventRepository.findByIdempotencyKey("my-key")).thenReturn(Optional.empty());
        when(eventRepository.findByUserIdAndScaleAndFamilyKeyAndStatusAndEventType(
                userId, UserDisciplineState.SCALE_TASK, family,
                UserDisciplineEvent.STATUS_CONFIRMED, UserDisciplineEvent.TYPE_STRIKE))
                .thenReturn(Optional.empty()) // pre-check
                .thenReturn(Optional.of(winner)); // after conflict
        when(stateRepository.findByUserIdAndScaleForUpdate(any(), any())).thenReturn(Optional.of(
                UserDisciplineState.builder()
                        .userId(userId).scale(UserDisciplineState.SCALE_TASK)
                        .monthYm("2026-03").monthCount(1).updatedAt(fixedNow).build()));
        when(eventRepository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("family ux"));

        Optional<UserDisciplineEvent> out = service.recordConfirmedStrike(
                userId, UserDisciplineState.SCALE_TASK, UserDisciplineEvent.ROLE_EXECUTOR,
                UserDisciplineEvent.REASON_EXEC_CANCEL_AFTER_TRAVEL,
                family, dealId, null, adminId, "cancel", "my-key");

        assertEquals(winner.getId(), out.orElseThrow().getId());
        verify(stateRepository, never()).save(any());
    }

    @Test
    void concurrentFirstStateCreate_retriesLockAfterPkConflict() {
        when(eventRepository.findByIdempotencyKey("k-state")).thenReturn(Optional.empty());
        when(eventRepository.findByUserIdAndScaleAndFamilyKeyAndStatusAndEventType(
                any(), any(), any(), any(), any())).thenReturn(Optional.empty());

        UserDisciplineState createdByPeer = UserDisciplineState.builder()
                .userId(userId)
                .scale(UserDisciplineState.SCALE_TASK)
                .monthYm("2026-03")
                .monthCount(0)
                .updatedAt(fixedNow)
                .build();
        when(stateRepository.findByUserIdAndScaleForUpdate(userId, UserDisciplineState.SCALE_TASK))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(createdByPeer));
        when(stateRepository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("pk"));
        when(eventRepository.saveAndFlush(any())).thenAnswer(inv -> {
            UserDisciplineEvent e = inv.getArgument(0);
            e.setId(UUID.randomUUID());
            return e;
        });
        when(stateRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Optional<UserDisciplineEvent> out = service.recordConfirmedStrike(
                userId, UserDisciplineState.SCALE_TASK, UserDisciplineEvent.ROLE_EXECUTOR,
                UserDisciplineEvent.REASON_EXEC_NOSHOW_CONFIRMED,
                DisciplineService.familyKeyExecArrivalFault(dealId),
                dealId, null, adminId, "s", "k-state");

        assertTrue(out.isPresent());
        assertEquals(1, createdByPeer.getMonthCount());
        verify(stateRepository, times(2)).findByUserIdAndScaleForUpdate(userId, UserDisciplineState.SCALE_TASK);
    }

    @Test
    void reconfirmExistingStrike_doesNotBumpCounter() {
        String family = DisciplineService.familyKeyExecArrivalFault(dealId);
        UserDisciplineEvent existing = UserDisciplineEvent.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .familyKey(family)
                .idempotencyKey("same")
                .status(UserDisciplineEvent.STATUS_CONFIRMED)
                .eventType(UserDisciplineEvent.TYPE_STRIKE)
                .build();
        when(eventRepository.findByIdempotencyKey("same")).thenReturn(Optional.of(existing));

        UserDisciplineState state = UserDisciplineState.builder()
                .userId(userId).scale(UserDisciplineState.SCALE_TASK)
                .monthYm("2026-03").monthCount(2).updatedAt(fixedNow).build();

        Optional<UserDisciplineEvent> out = service.recordConfirmedStrike(
                userId, UserDisciplineState.SCALE_TASK, UserDisciplineEvent.ROLE_EXECUTOR,
                UserDisciplineEvent.REASON_EXEC_NOSHOW_CONFIRMED,
                family, dealId, null, adminId, "again", "same");

        assertEquals(existing.getId(), out.orElseThrow().getId());
        assertEquals(2, state.getMonthCount());
        verify(eventRepository, never()).saveAndFlush(any());
        verify(stateRepository, never()).save(any());
    }

    @Test
    void isBlocked_usesNewStateOnly() {
        when(stateRepository.findByUserIdAndScale(userId, UserDisciplineState.SCALE_TASK))
                .thenReturn(Optional.of(UserDisciplineState.builder()
                        .userId(userId)
                        .scale(UserDisciplineState.SCALE_TASK)
                        .monthYm("2026-03")
                        .monthCount(0)
                        .blockedUntil(fixedNow.plusSeconds(60))
                        .updatedAt(fixedNow)
                        .build()));
        assertTrue(service.isBlocked(userId, UserDisciplineState.SCALE_TASK));
        verify(userRepository, never()).findById(any());
    }

    @Test
    void snapshot_monthMismatchShowsZeroCount() {
        when(stateRepository.findByUserIdAndScale(userId, UserDisciplineState.SCALE_TASK))
                .thenReturn(Optional.of(UserDisciplineState.builder()
                        .userId(userId).scale(UserDisciplineState.SCALE_TASK)
                        .monthYm("2026-01").monthCount(3)
                        .blockedUntil(null).updatedAt(fixedNow).build()));
        when(stateRepository.findByUserIdAndScale(userId, UserDisciplineState.SCALE_RENTAL))
                .thenReturn(Optional.empty());

        var snap = service.snapshotForUser(userId);
        @SuppressWarnings("unchecked")
        var task = (java.util.Map<String, Object>) snap.get("task");
        assertEquals(0, task.get("month_count"));
        assertEquals("2026-03", task.get("month_ym"));
        assertEquals(false, task.get("blocked"));
    }
}
