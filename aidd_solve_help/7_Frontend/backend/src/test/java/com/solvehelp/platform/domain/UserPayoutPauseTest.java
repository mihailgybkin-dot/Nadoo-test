package com.solvehelp.platform.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.junit.jupiter.api.Assertions.*;

class UserPayoutPauseTest {

    @Test
    void payoutPausedWithoutUntilBlocks() {
        User u = User.builder().payoutPaused(true).build();
        assertTrue(u.isPayoutCurrentlyPaused());
    }

    @Test
    void payoutPausedUntilInFutureBlocks() {
        User u = User.builder()
                .payoutPaused(true)
                .payoutPausedUntil(Instant.now().plus(2, ChronoUnit.HOURS))
                .build();
        assertTrue(u.isPayoutCurrentlyPaused());
    }

    @Test
    void expiredUntilClearsPause() {
        User u = User.builder()
                .payoutPaused(true)
                .payoutPausedUntil(Instant.now().minus(1, ChronoUnit.HOURS))
                .build();
        assertFalse(u.isPayoutCurrentlyPaused());
    }

    @Test
    void notPausedAllowsWithdraw() {
        User u = User.builder().payoutPaused(false).build();
        assertFalse(u.isPayoutCurrentlyPaused());
    }
}
