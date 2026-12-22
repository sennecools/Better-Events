package com.betterevents;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RoundTest {
    private static final UUID A = new UUID(0, 1);
    private static final UUID B = new UUID(0, 2);
    private static final UUID C = new UUID(0, 3);
    private static final UUID D = new UUID(0, 4);
    private static final List<String> PROFILES = List.of("vanilla", "atm10", "allthemons");

    private static String profileFor(EventType type) {
        return PROFILES.stream().filter(type::allowed).findFirst().orElseThrow();
    }

    private static Round round(EventType type) {
        return round(type, 42);
    }

    private static Round round(EventType type, long seed) {
        return new Round(type, profileFor(type), 1_000, 2_000, new Random(seed));
    }

    private static String sorted(String text) {
        char[] letters = text.toLowerCase(Locale.ROOT).toCharArray();
        Arrays.sort(letters);
        return new String(letters);
    }

    private static String answerTo(Round round, String profile) {
        if (round.type() == EventType.TRIVIA) {
            return RoundContent.questions(profile).stream().filter(question -> question.text().equals(round.prompt()))
                    .findFirst().orElseThrow().answers().iterator().next();
        }
        String scrambled = round.prompt().substring(round.prompt().lastIndexOf(' ') + 1);
        return RoundContent.words(profile).stream().filter(word -> sorted(word).equals(sorted(scrambled))).findFirst().orElseThrow();
    }

    @Test
    void typesAreLimitedToTheirProfile() {
        Set<EventType> shared = Set.of(EventType.SCAVENGER_HUNT, EventType.FISHING_DERBY, EventType.TRIVIA, EventType.WORD_SCRAMBLE);
        Set<EventType> atm10 = Set.of(EventType.VARIETY_MOB_BOUNTY, EventType.PRECISION_CRAFT);
        for (EventType type : EventType.values()) {
            assertEquals(shared.contains(type), type.allowed("vanilla"), type.id());
            assertEquals(shared.contains(type) || atm10.contains(type), type.allowed("ATM10"), type.id());
            assertEquals(!atm10.contains(type), type.allowed("allthemons"), type.id());
        }
    }

    @Test
    void parsesIdsAndMarksOnlyChatEventsAsFlash() {
        for (EventType type : EventType.values()) {
            assertEquals(Optional.of(type), EventType.parse(type.id()));
            assertEquals(type == EventType.TRIVIA || type == EventType.WORD_SCRAMBLE, type.flash());
        }
        assertEquals(Optional.of(EventType.TRIVIA), EventType.parse(" TRIVIA "));
        assertEquals(Optional.empty(), EventType.parse("nope"));
        assertEquals(Optional.empty(), EventType.parse(null));
    }

    @Test
    void exposesTimesAndPromptAndRejectsInvalidDuration() {
        for (EventType type : EventType.values()) {
            Round round = round(type);
            assertEquals(type, round.type());
            assertEquals(1_000, round.startMillis());
            assertEquals(2_000, round.endMillis());
            assertFalse(round.prompt().isBlank());
            assertTrue(round.standings().isEmpty());
            assertEquals(0, round.total());
        }
        assertThrows(IllegalArgumentException.class, () -> new Round(EventType.TRIVIA, "atm10", 2, 2, new Random(1)));
    }

    @Test
    void sameSeedGivesSameRound() {
        for (EventType type : EventType.values()) {
            assertEquals(round(type, 9).targets(), round(type, 9).targets());
            assertEquals(round(type, 9).prompt(), round(type, 9).prompt());
        }
    }

    @Test
    void actionsOfOtherTypesScoreNothing() {
        for (EventType type : EventType.values()) {
            Round round = round(type);
            String target = round.targets().isEmpty() ? "minecraft:dirt" : round.targets().getFirst();
            if (type != EventType.TRIVIA && type != EventType.WORD_SCRAMBLE) {
                assertEquals(0, round.answer(A, "A", "12"));
            }
            if (type != EventType.SCAVENGER_HUNT) {
                assertEquals(0, round.submit(A, "A", target));
            }
            if (type != EventType.FISHING_DERBY) {
                assertEquals(0, round.fish(A, "A", 0, 0, 0, 0, 0, true));
            }
            if (type != EventType.VARIETY_MOB_BOUNTY) {
                assertEquals(0, round.kill(A, "A", target));
            }
            if (type != EventType.PRECISION_CRAFT) {
                assertEquals(0, round.craft(A, "A", target));
            }
            if (type != EventType.TYPE_CATCH_CONTEST) {
                assertEquals(0, round.capture(A, "A", "x", Set.of(target), 186, true));
            }
            if (type != EventType.BATTLE_BLITZ) {
                assertEquals(0, round.battle(A, "A", 1, 100));
            }
            if (type != EventType.APRICORN_HARVEST) {
                assertEquals(0, round.harvest(A, "A"));
            }
            assertTrue(round.standings().isEmpty(), type.id());
        }
    }

    @Test
    void huntPicksFiveOrSixItemsFromDifferentCategories() {
        Set<Integer> sizes = new HashSet<>();
        Random rng = new Random(42);
        for (int i = 0; i < 200; i++) {
            List<String> targets = new Round(EventType.SCAVENGER_HUNT, "vanilla", 1, 2, rng).targets();
            sizes.add(targets.size());
            for (List<String> category : RoundContent.HUNT_CATEGORIES) {
                assertTrue(targets.stream().filter(category::contains).count() <= 1);
            }
        }
        assertEquals(Set.of(5, 6), sizes);
    }

    @Test
    void huntScoresEachItemOncePerPlayerWithSpeedBonus() {
        Round round = round(EventType.SCAVENGER_HUNT);
        String item = round.targets().getFirst();
        assertEquals(15, round.submit(A, "A", item));
        assertEquals(0, round.submit(A, "A", item));
        assertEquals(13, round.submit(B, "B", item));
        assertEquals(11, round.submit(C, "C", item));
        assertEquals(10, round.submit(D, "D", item));
        assertEquals(15, round.submit(D, "D", round.targets().get(1)));
        assertEquals(0, round.submit(A, "A", "minecraft:dirt"));
        assertEquals(25, round.score(D));
        assertEquals(64, round.total());
    }

    @Test
    void craftIncludesBrewingAndScoresLikeCompletions() {
        for (int seed = 0; seed < 50; seed++) {
            List<String> targets = round(EventType.PRECISION_CRAFT, seed).targets();
            assertEquals(5, targets.size());
            assertEquals(5, Set.copyOf(targets).size());
            assertTrue(targets.contains("minecraft:strong_healing"));
        }
        Round round = round(EventType.PRECISION_CRAFT);
        assertEquals(15, round.craft(A, "A", "minecraft:strong_healing"));
        assertEquals(0, round.craft(A, "A", "minecraft:strong_healing"));
        assertEquals(13, round.craft(B, "B", "minecraft:strong_healing"));
        assertEquals(0, round.craft(B, "B", "minecraft:healing"));
    }

    @Test
    void quizRewardsFirstThreeDistinctPlayers() {
        for (EventType type : List.of(EventType.TRIVIA, EventType.WORD_SCRAMBLE)) {
            for (String profile : PROFILES) {
                Round round = new Round(type, profile, 1, 2, new Random(5));
                String answer = answerTo(round, profile);
                assertTrue(round.targets().isEmpty());
                assertEquals(0, round.answer(A, "A", "definitely wrong"));
                assertEquals(10, round.answer(A, "A", "  " + answer.toUpperCase(Locale.ROOT) + "! "));
                assertEquals(0, round.answer(A, "A", answer));
                assertEquals(6, round.answer(B, "B", answer));
                assertEquals(3, round.answer(C, "C", answer));
                assertEquals(0, round.answer(D, "D", answer));
                assertEquals(0, round.rank(D));
                assertEquals(3, round.standings().size());
            }
        }
    }

    @Test
    void quizContentIsProfileSpecificAndReachable() {
        for (String profile : PROFILES) {
            for (RoundContent.Question question : RoundContent.questions(profile)) {
                for (String answer : question.answers()) {
                    assertTrue(question.accepts(answer), question.text() + " -> " + answer);
                }
            }
        }
        assertEquals(RoundContent.questions("vanilla"), RoundContent.questions("other"));
        assertTrue(RoundContent.questions("ATM10").size() > RoundContent.questions("vanilla").size());
        assertTrue(RoundContent.words("atm10").contains("allthemodium"));
        assertFalse(RoundContent.words("allthemons").contains("allthemodium"));
        assertEquals("nether", RoundContent.normalize("The Nether!"));
        assertEquals("poke ball", RoundContent.normalize("a  Poké-Ball"));
    }

    @Test
    void scrambleNeverShowsTheAnswerAndHasOneSolution() {
        for (String profile : PROFILES) {
            List<String> words = RoundContent.words(profile);
            assertEquals(words.size(), words.stream().map(RoundTest::sorted).distinct().count());
            for (String word : words) {
                for (int seed = 0; seed < 30; seed++) {
                    String text = RoundContent.scramble(word, new Random(seed)).text();
                    String scrambled = text.substring(text.lastIndexOf(' ') + 1);
                    assertNotEquals(word, scrambled.toLowerCase(Locale.ROOT));
                    assertEquals(sorted(word), sorted(scrambled));
                }
            }
        }
        for (int seed = 0; seed < 20; seed++) {
            assertEquals("Unscramble this word: BA", RoundContent.scramble("ab", new Random(seed)).text());
        }
    }

    @Test
    void fishingNeedsVarianceAfterTheFirstCatch() {
        Round round = round(EventType.FISHING_DERBY);
        assertEquals(5, round.fish(A, "A", 10, 64, 10, 179.9f, 20, false));
        assertEquals(0, round.fish(A, "A", 10, 64, 10, 179.9f, 20, false));
        assertEquals(0, round.fish(A, "A", 10, 64, 10, 179.9f, 20, true));
        assertEquals(0, round.fish(A, "A", 10.01, 64, 10, -180f, 20.1f, false));
        assertEquals(5, round.fish(A, "A", 10, 64, 10, 178f, 20, false));
        assertEquals(5, round.fish(A, "A", 10, 64, 10, 178f, 21, false));
        assertEquals(15, round.fish(A, "A", 10.1, 64, 10, 178f, 21, true));
        assertEquals(5, round.fish(B, "B", 10.1, 64, 10, 178f, 21, false));
        assertEquals(30, round.score(A));
    }

    @Test
    void bountyScoresUniqueMobsAndTriplesTheTarget() {
        Round round = round(EventType.VARIETY_MOB_BOUNTY);
        assertEquals(1, round.targets().size());
        String target = round.targets().getFirst();
        assertEquals(3, round.kill(A, "A", target));
        assertEquals(0, round.kill(A, "A", target));
        assertEquals(1, round.kill(A, "A", "allthemodium:piglich"));
        assertEquals(0, round.kill(A, "A", "allthemodium:piglich"));
        assertEquals(3, round.kill(B, "B", target));
        assertEquals(0, round.kill(C, "C", "minecraft:player"));
        assertEquals(0, round.kill(C, "C", "minecraft:armor_stand"));
        assertEquals(0, round.rank(C));
    }

    @Test
    void catchScoresUniqueSpeciesOfTheChosenTypeWithBonuses() {
        Round round = round(EventType.TYPE_CATCH_CONTEST);
        String type = round.targets().getFirst();
        assertEquals(type.toLowerCase(Locale.ROOT), type);
        assertTrue(round.prompt().contains(type));
        assertEquals(0, round.capture(A, "A", "wrong", Set.of("ice"), 186, true));
        assertEquals(10, round.capture(A, "A", "one", Set.of(type, "ice"), 149, false));
        assertEquals(0, round.capture(A, "A", "ONE", Set.of(type), 186, true));
        assertEquals(15, round.capture(A, "A", "two", Set.of(type.toUpperCase(Locale.ROOT)), 150, false));
        assertEquals(25, round.capture(A, "A", "three", Set.of(type), 0, true));
        assertEquals(30, round.capture(B, "B", "one", Set.of(type), 186, true));
        assertEquals(50, round.score(A));
    }

    @Test
    void battleAddsCappedBonusForStrongerOpponents() {
        Round round = round(EventType.BATTLE_BLITZ);
        assertEquals(5, round.battle(A, "A", 50, 50));
        assertEquals(5, round.battle(A, "A", 100, 5));
        assertEquals(12, round.battle(A, "A", 20, 27));
        assertEquals(15, round.battle(A, "A", 1, 100));
    }

    @Test
    void harvestScoresEachApricorn() {
        Round round = round(EventType.APRICORN_HARVEST);
        for (int i = 0; i < 4; i++) {
            assertEquals(1, round.harvest(A, "A"));
        }
        assertEquals(4, round.score(A));
    }

    @Test
    void standingsBreakTiesByWhoReachedTheScoreFirst() {
        Round round = round(EventType.APRICORN_HARVEST);
        round.harvest(A, "A");
        round.harvest(B, "B");
        assertEquals(List.of(A, B), round.standings().stream().map(Round.Entry::id).toList());
        round.harvest(B, "B");
        round.harvest(A, "Renamed");
        round.harvest(C, "C");
        assertEquals(List.of(new Round.Entry(B, "B", 2), new Round.Entry(A, "Renamed", 2), new Round.Entry(C, "C", 1)),
                round.standings());
        assertEquals(1, round.rank(B));
        assertEquals(2, round.rank(A));
        assertEquals(3, round.rank(C));
        assertEquals(0, round.rank(D));
        assertEquals(0, round.score(D));
        assertEquals(5, round.total());
    }
}
