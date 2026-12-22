package com.betterevents;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class BrewLedgerTest {
    private static final String HEALING = "minecraft:healing";
    private static final String STRONG = "minecraft:strong_healing";

    private final BrewLedger ledger = new BrewLedger();
    private final Object round = new Object();

    private void brew(Object currentRound, List<String> before, List<String> after) {
        ledger.begin(before);
        ledger.finish(currentRound, after);
    }

    @Test
    void eachBrewedPotionScoresOnce() {
        brew(round, List.of(HEALING, HEALING, ""), List.of(STRONG, STRONG, ""));
        assertTrue(ledger.take(round, STRONG));
        assertTrue(ledger.take(round, STRONG));
        assertFalse(ledger.take(round, STRONG));
        assertFalse(ledger.take(round, ""));
    }

    @Test
    void unchangedPotionEarnsNoCredit() {
        brew(round, List.of(STRONG, HEALING, ""), List.of(STRONG, STRONG, ""));
        assertTrue(ledger.take(round, STRONG));
        assertFalse(ledger.take(round, STRONG));
    }

    @Test
    void creditsDoNotCarryIntoAnotherRound() {
        brew(round, List.of(HEALING), List.of(STRONG));
        assertFalse(ledger.take(new Object(), STRONG));
        assertFalse(ledger.take(round, STRONG));
    }

    @Test
    void brewsOutsideARoundEarnNoCredit() {
        brew(null, List.of(HEALING), List.of(STRONG));
        assertFalse(ledger.take(null, STRONG));
        assertFalse(ledger.take(round, STRONG));
    }

    @Test
    void finishWithoutBeginEarnsNoCredit() {
        ledger.finish(round, List.of(STRONG));
        assertFalse(ledger.take(round, STRONG));
    }
}
