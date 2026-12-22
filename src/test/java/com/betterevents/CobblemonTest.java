package com.betterevents;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CobblemonTest {

    @Test
    void vanillaEventsNeverDependOnCobblemon() {
        for (String id : new String[]{"scavenger_hunt", "fishing_derby", "trivia", "word_scramble", "variety_mob_bounty", "precision_craft"}) {
            assertTrue(Cobblemon.available(EventType.parse(id).orElseThrow()), id);
        }
    }

    @Test
    void hookedEventsStayUnavailableWithoutAnInstalledHook() {
        assertFalse(Cobblemon.available(EventType.TYPE_CATCH_CONTEST));
        assertFalse(Cobblemon.available(EventType.BATTLE_BLITZ));
    }
}
