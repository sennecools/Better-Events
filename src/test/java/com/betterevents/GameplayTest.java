package com.betterevents;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class GameplayTest {
    private final List<String> consumed = new ArrayList<>();

    private Gameplay.Candidate stack(String label, String id, boolean held, boolean plain) {
        return new Gameplay.Candidate(id, held, plain, () -> consumed.add(label));
    }

    @Test
    void consumesOnlyScoringItems() {
        int points = Gameplay.submitEach(
                List.of(stack("dirt", "minecraft:dirt", true, true), stack("clock", "minecraft:clock", false, true)),
                id -> id.equals("minecraft:clock") ? 5 : 0);
        assertEquals(5, points);
        assertEquals(List.of("clock"), consumed);
    }

    @Test
    void takesOneOfEachItemAndPrefersTheHeldStack() {
        int points = Gameplay.submitEach(
                List.of(stack("stored", "minecraft:clock", false, true), stack("held", "minecraft:clock", true, true),
                        stack("compass", "minecraft:compass", false, true)),
                id -> 3);
        assertEquals(6, points);
        assertEquals(List.of("held", "compass"), consumed);
    }

    @Test
    void customisedItemsNeedToBeHeld() {
        assertEquals(0, Gameplay.submitEach(List.of(stack("named", "minecraft:clock", false, false)), id -> 1));
        assertTrue(consumed.isEmpty());
        assertEquals(1, Gameplay.submitEach(List.of(stack("named", "minecraft:clock", true, false)), id -> 1));
        assertEquals(List.of("named"), consumed);
    }

    @Test
    void customisedStackDoesNotHideAPlainOne() {
        int points = Gameplay.submitEach(
                List.of(stack("named", "minecraft:clock", false, false), stack("plain", "minecraft:clock", false, true)),
                id -> 1);
        assertEquals(1, points);
        assertEquals(List.of("plain"), consumed);
    }

    @Test
    void recognisesFishingTreasure() {
        assertTrue(Gameplay.isTreasure("minecraft:nautilus_shell", false));
        assertTrue(Gameplay.isTreasure("minecraft:bow", true));
        assertFalse(Gameplay.isTreasure("minecraft:fishing_rod", false));
        assertFalse(Gameplay.isTreasure("minecraft:cod", false));
    }
}
