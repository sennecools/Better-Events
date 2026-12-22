package com.betterevents;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Credits real brews per round, so re-inserting a finished potion into a stand never scores. */
final class BrewLedger {
    private final Map<String, Integer> credits = new HashMap<>();
    private List<String> before = List.of();
    private Object round;

    void begin(List<String> potions) {
        before = List.copyOf(potions);
    }

    void finish(Object currentRound, List<String> potions) {
        List<String> previous = before;
        before = List.of();
        switchTo(currentRound);
        if (round == null || previous.size() != potions.size()) {
            return;
        }
        for (int slot = 0; slot < potions.size(); slot++) {
            String brewed = potions.get(slot);
            if (!brewed.isEmpty() && !brewed.equals(previous.get(slot))) {
                credits.merge(brewed, 1, Integer::sum);
            }
        }
    }

    boolean take(Object currentRound, String potion) {
        switchTo(currentRound);
        Integer left = credits.get(potion);
        if (left == null) {
            return false;
        }
        credits.computeIfPresent(potion, (id, count) -> count > 1 ? count - 1 : null);
        return true;
    }

    private void switchTo(Object currentRound) {
        if (round != currentRound) {
            round = currentRound;
            credits.clear();
        }
    }
}
