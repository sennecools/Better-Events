package com.betterevents;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.betterevents.EventType.Mode;
import com.betterevents.Round.Ahead;
import com.betterevents.Round.Attempt;
import com.betterevents.Round.Verdict;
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
    private static final List<EventType> QUIZZES = List.of(EventType.TRIVIA, EventType.WORD_SCRAMBLE);
    private static final List<EventType> LISTS =
            List.of(EventType.SCAVENGER_HUNT, EventType.PRECISION_CRAFT, EventType.VARIETY_MOB_BOUNTY);
    private static final List<EventType> POINTS = List.of(
            EventType.FISHING_DERBY, EventType.TYPE_CATCH_CONTEST, EventType.BATTLE_BLITZ, EventType.APRICORN_HARVEST);

    private static String profileFor(EventType type) {
        return PROFILES.stream().filter(type::allowed).findFirst().orElseThrow();
    }

    private static Round round(EventType type) {
        return round(type, 42);
    }

    private static Round round(EventType type, long seed) {
        return new Round(type, profileFor(type), 1_000, 2_000, new Random(seed));
    }

    private static int score(Round round, UUID id, int turn) {
        return switch (round.type()) {
            case FISHING_DERBY -> round.fish(id, "P", turn, 64, 0, 0, 0, false);
            case TYPE_CATCH_CONTEST -> round.capture(id, "P", "species" + turn, Set.of(round.targets().getFirst()), 0, false);
            case BATTLE_BLITZ -> round.battle(id, "P", 50, 50);
            case APRICORN_HARVEST -> round.harvest(id, "P");
            default -> throw new IllegalArgumentException(round.type().id());
        };
    }

    private static void harvest(Round round, UUID id, int times) {
        for (int i = 0; i < times; i++) {
            round.harvest(id, "P");
        }
    }

    private static int complete(Round round, UUID id, String name, String target) {
        return switch (round.type()) {
            case SCAVENGER_HUNT -> round.submit(id, name, target);
            case PRECISION_CRAFT -> round.craft(id, name, target);
            case VARIETY_MOB_BOUNTY -> round.kill(id, name, target);
            default -> throw new IllegalArgumentException(round.type().id());
        };
    }

    private static String sorted(String text) {
        char[] letters = text.toLowerCase(Locale.ROOT).toCharArray();
        Arrays.sort(letters);
        return new String(letters);
    }

    private static String answerTo(Round round, String profile) {
        if (round.type() == EventType.TRIVIA) {
            return RoundContent.questions(profile).stream().filter(question -> question.text().equals(round.prompt()))
                    .findFirst().orElseThrow().answers().getFirst();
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
    void everyTypeHasOneModeWithALowerCaseId() {
        for (EventType type : EventType.values()) {
            Mode expected = POINTS.contains(type) ? Mode.RANKING : LISTS.contains(type) ? Mode.FINISH : Mode.ANSWER;
            assertEquals(expected, type.mode(), type.id());
        }
        assertEquals(List.of("ranking", "finish", "answer"), Arrays.stream(Mode.values()).map(Mode::id).toList());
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
            if (!QUIZZES.contains(type)) {
                assertEquals(Verdict.WRONG, round.answer(A, "A", "12"));
                assertNull(round.lastAttempt(A));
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
    void listsScoreEachTargetOncePerPlayerWithoutSpeedBonus() {
        for (EventType type : LISTS) {
            Round round = round(type);
            String target = round.targets().getFirst();
            for (UUID id : List.of(A, B, C, D)) {
                assertEquals(10, complete(round, id, "P", target), type.id());
                assertEquals(0, complete(round, id, "P", target), type.id());
                assertEquals(10, round.score(id));
                assertEquals(1, round.progress(id));
            }
            assertEquals(0, complete(round, A, "A", "minecraft:dirt"));
            assertEquals(40, round.total());
        }
    }

    @Test
    void listGoalIsReachedOnlyWithEveryTarget() {
        for (EventType type : LISTS) {
            Round round = round(type);
            List<String> targets = round.targets();
            assertEquals(targets.size(), round.goal());
            for (int i = 0; i < targets.size(); i++) {
                assertFalse(round.reached(A), type.id());
                assertFalse(round.done(A, targets.get(i)));
                complete(round, A, "A", targets.get(i));
                assertTrue(round.done(A, targets.get(i)));
                assertEquals(i + 1, round.progress(A));
            }
            assertTrue(round.reached(A), type.id());
            assertEquals(targets.size() * 10, round.score(A));
            assertFalse(round.done(A, "minecraft:dirt"));
            assertFalse(round.done(B, targets.getFirst()));
            assertFalse(round.reached(B));
        }
    }

    @Test
    void craftPicksFourItemsAndBrewing() {
        for (int seed = 0; seed < 50; seed++) {
            List<String> targets = round(EventType.PRECISION_CRAFT, seed).targets();
            assertEquals(5, targets.size());
            assertEquals(5, Set.copyOf(targets).size());
            assertTrue(targets.contains("minecraft:strong_healing"));
        }
        Round round = round(EventType.PRECISION_CRAFT);
        assertEquals(10, round.craft(A, "A", "minecraft:strong_healing"));
        assertEquals(0, round.craft(A, "A", "minecraft:healing"));
    }

    @Test
    void everyRightQuizAnswerScoresTheSameWithoutAWinnerLimit() {
        for (EventType type : QUIZZES) {
            for (String profile : PROFILES) {
                Round round = new Round(type, profile, 1, 2, new Random(5));
                String answer = answerTo(round, profile);
                assertTrue(round.targets().isEmpty());
                assertEquals(1, round.goal());
                for (int player = 1; player <= 25; player++) {
                    UUID id = new UUID(1, player);
                    assertFalse(round.reached(id));
                    assertEquals(Verdict.RIGHT, round.answer(id, "P" + player, "  " + answer.toUpperCase(Locale.ROOT) + "! "));
                    assertEquals(10, round.score(id));
                    assertEquals(1, round.progress(id));
                    assertTrue(round.reached(id));
                    assertEquals(player, round.rank(id));
                }
                assertEquals(25, round.standings().size());
                assertEquals(250, round.total());
            }
        }
    }

    @Test
    void quizCountsTriesButScoresEachPlayerOnce() {
        for (EventType type : QUIZZES) {
            Round round = round(type);
            String answer = answerTo(round, profileFor(type));
            assertNull(round.lastAttempt(A));
            assertEquals(Verdict.WRONG, round.answer(A, "A", "definitely wrong"));
            assertEquals(Verdict.WRONG, round.answer(A, "A", "definitely wrong"));
            assertEquals(new Attempt(Verdict.WRONG, 2), round.lastAttempt(A));
            assertTrue(round.standings().isEmpty());
            assertEquals(0, round.rank(A));
            assertEquals(0, round.progress(A));

            assertEquals(Verdict.RIGHT, round.answer(A, "A", answer));
            assertEquals(new Attempt(Verdict.RIGHT, 3), round.lastAttempt(A));
            assertEquals(Verdict.ALREADY, round.answer(A, "A", answer));
            assertEquals(Verdict.ALREADY, round.answer(A, "A", "definitely wrong"));
            assertEquals(new Attempt(Verdict.ALREADY, 5), round.lastAttempt(A));
            assertEquals(10, round.score(A));
            assertEquals(10, round.total());
            assertNull(round.lastAttempt(B));
        }
    }

    @Test
    void solutionIsOnlyKnownToTheFilterAndSolution() {
        for (EventType type : QUIZZES) {
            for (int seed = 0; seed < 50; seed++) {
                Round round = round(type, seed);
                String answer = answerTo(round, profileFor(type));
                round.answer(A, "A", answer);
                assertEquals(answer, round.solution());
                assertTrue(round.filter().conceals(answer));
                assertTrue(round.targets().isEmpty());
                if (type == EventType.WORD_SCRAMBLE) {
                    for (Object shown : List.of(round, round.prompt(), round.standings(), round.lastAttempt(A))) {
                        assertFalse(shown.toString().toLowerCase(Locale.ROOT).contains(answer), shown.toString());
                    }
                }
            }
        }
        for (EventType type : EventType.values()) {
            if (!QUIZZES.contains(type)) {
                assertNull(round(type).solution());
                assertEquals(AnswerFilter.NONE, round(type).filter());
            }
        }
    }

    @Test
    void onlyTheWordRoundFiltersSameLetters() {
        Round word = round(EventType.WORD_SCRAMBLE);
        String scrambled = word.prompt().substring(word.prompt().lastIndexOf(' ') + 1);
        assertTrue(word.filter().scrambles(scrambled));
        assertEquals(Verdict.WRONG, word.answer(A, "A", scrambled));
        Round trivia = round(EventType.TRIVIA);
        assertFalse(trivia.filter().scrambles(new StringBuilder(trivia.solution()).reverse().toString()));
    }

    @Test
    void quizContentIsProfileSpecificAndReachable() {
        for (String profile : PROFILES) {
            for (RoundContent.Question question : RoundContent.questions(profile)) {
                AnswerFilter filter = new AnswerFilter(question.answers(), false);
                for (String answer : question.answers()) {
                    assertTrue(filter.accepts(answer), question.text() + " -> " + answer);
                }
            }
        }
        assertEquals(RoundContent.questions("vanilla"), RoundContent.questions("other"));
        assertTrue(RoundContent.questions("ATM10").size() > RoundContent.questions("vanilla").size());
        assertTrue(RoundContent.words("atm10").contains("allthemodium"));
        assertFalse(RoundContent.words("allthemons").contains("allthemodium"));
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
            assertEquals("Unscramble BA", RoundContent.scramble("ab", new Random(seed)).text());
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
    void bountyListsThreeCommonMobsAndOneRareMob() {
        for (int seed = 0; seed < 50; seed++) {
            List<String> targets = round(EventType.VARIETY_MOB_BOUNTY, seed).targets();
            assertEquals(4, Set.copyOf(targets).size());
            assertEquals(3, targets.stream().filter(RoundContent.COMMON_MOBS::contains).count());
            assertEquals(1, targets.stream().filter(RoundContent.RARE_MOBS::contains).count());
        }
        Round round = round(EventType.VARIETY_MOB_BOUNTY);
        for (String other : List.of("allthemodium:piglich", "minecraft:player", "minecraft:armor_stand")) {
            assertEquals(0, round.kill(A, "A", other));
        }
        assertTrue(round.standings().isEmpty());
    }

    @Test
    void rankingHasNoGoalAndKeepsScoringFarPastFifty() {
        for (EventType type : POINTS) {
            Round round = round(type);
            for (int i = 1; i <= 200; i++) {
                assertTrue(score(round, A, i) > 0, type.id());
                assertFalse(round.reached(A), type.id());
            }
            assertTrue(round.score(A) >= 200, type.id());
            assertEquals(round.score(A), round.total());
            assertFalse(round.reached(B));
            assertThrows(IllegalStateException.class, round::goal, type.id());
            assertThrows(IllegalStateException.class, () -> round.progress(A), type.id());
            assertThrows(IllegalStateException.class, () -> round.progress(B), type.id());
        }
    }

    @Test
    void rankingPromptsSayMostPointsWinsWithoutAGoal() {
        for (EventType type : POINTS) {
            String prompt = round(type).prompt();
            assertTrue(prompt.contains("Most points when the time is up wins."), prompt);
            for (String old : List.of("until you have", "goal", "reach", "50")) {
                assertFalse(prompt.toLowerCase(Locale.ROOT).contains(old), prompt);
            }
        }
    }

    @Test
    void aheadIsTheNextPlaceAndThePointsNeededToTakeIt() {
        Round round = round(EventType.APRICORN_HARVEST);
        harvest(round, A, 5);
        harvest(round, B, 3);
        harvest(round, C, 3);
        assertEquals(Optional.empty(), round.ahead(A));
        assertEquals(Optional.of(new Ahead(1, 3)), round.ahead(B));
        assertEquals(Optional.of(new Ahead(2, 1)), round.ahead(C));

        harvest(round, C, 1);
        assertEquals(2, round.rank(C));
        assertEquals(Optional.of(new Ahead(1, 2)), round.ahead(C));
        assertEquals(Optional.of(new Ahead(2, 2)), round.ahead(B));

        harvest(round, D, 1);
        assertEquals(Optional.of(new Ahead(3, 3)), round.ahead(D));
    }

    @Test
    void aheadWithoutPointsIsTheLastPodiumPlaceThatIsOpenOrBeatable() {
        Round round = round(EventType.APRICORN_HARVEST);
        assertEquals(Optional.of(new Ahead(1, 1)), round.ahead(D));
        harvest(round, A, 9);
        assertEquals(Optional.of(new Ahead(2, 1)), round.ahead(D));
        harvest(round, B, 6);
        assertEquals(Optional.of(new Ahead(3, 1)), round.ahead(D));
        harvest(round, C, 4);
        assertEquals(Optional.of(new Ahead(3, 5)), round.ahead(D));
        harvest(round, new UUID(0, 5), 2);
        assertEquals(Optional.of(new Ahead(3, 5)), round.ahead(D));
        assertTrue(round.standings().stream().noneMatch(entry -> entry.id().equals(D)));

        harvest(round, D, 5);
        assertEquals(3, round.rank(D));
    }

    @Test
    void aheadIsEmptyOutsideRanking() {
        for (EventType type : EventType.values()) {
            assertEquals(POINTS.contains(type), round(type).ahead(A).isPresent(), type.id());
        }
        Round hunt = round(EventType.SCAVENGER_HUNT);
        hunt.submit(A, "A", hunt.targets().get(0));
        hunt.submit(A, "A", hunt.targets().get(1));
        hunt.submit(B, "B", hunt.targets().get(0));
        assertEquals(Optional.empty(), hunt.ahead(B));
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
