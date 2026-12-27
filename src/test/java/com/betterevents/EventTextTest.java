package com.betterevents;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.betterevents.Config.Reward;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

class EventTextTest {
    private static final UUID ALEX = new UUID(0, 1);
    private static final long END = 90_000;
    private static final int SUBTITLE = 45;
    private static final int BAR = 95;

    private static String profile(EventType type) {
        return List.of("atm10", "allthemons").stream().filter(type::allowed).findFirst().orElseThrow();
    }

    private static Round round(EventType type, long seed) {
        return new Round(type, profile(type), 0, END, new Random(seed), Config.defaults().pointsGoal(type));
    }

    private static Round round(EventType type) {
        return round(type, 1);
    }

    private static List<Round> rounds(EventType type) {
        return LongStream.range(0, 200).mapToObj(seed -> round(type, seed)).toList();
    }

    private static String bar(Round round) {
        return EventText.bar(round, ALEX, END - 72_000);
    }

    @Test
    void scrambleSaysWhereToTypeTheWord() {
        Round round = round(EventType.WORD_SCRAMBLE);
        assertTrue(EventText.task(round).matches("Unscramble [A-Z]+"), EventText.task(round));
        assertEquals(EventText.task(round) + ": type the word in chat - 1:12", bar(round));
        assertEquals(Round.Verdict.RIGHT, round.answer(ALEX, "Alex", round.solution()));
        assertEquals("You got it! Reward when the round ends - 1:12", bar(round));
    }

    @Test
    void longTriviaQuestionsLeaveTheBar() {
        boolean shortSeen = false;
        boolean longSeen = false;
        for (Round round : rounds(EventType.TRIVIA)) {
            String question = EventText.task(round);
            assertEquals(round.prompt(), question);
            if (question.length() <= 55) {
                shortSeen = true;
                assertEquals(question + " Type the answer in chat - 1:12", bar(round));
            } else {
                longSeen = true;
                assertEquals("Trivia: type the answer in chat (/event shows the question) - 1:12", bar(round));
            }
        }
        assertTrue(shortSeen && longSeen);
    }

    @Test
    void theWordIsNeverInItsOwnTexts() {
        for (Round round : rounds(EventType.WORD_SCRAMBLE)) {
            String open = EventText.task(round) + bar(round);
            round.answer(ALEX, "Alex", round.solution());
            String texts = (open + EventText.task(round) + bar(round)).toLowerCase(Locale.ROOT);
            assertFalse(texts.contains(round.solution()), texts);
        }
    }

    @Test
    void huntCountsHandedInItems() {
        Round round = round(EventType.SCAVENGER_HUNT);
        int goal = round.targets().size();
        assertEquals("Find the " + goal + " items, then use /event submit", EventText.task(round));
        assertEquals("Find the items, then /event submit: 0/" + goal + " - 1:12", bar(round));
        round.submit(ALEX, "Alex", round.targets().getFirst());
        assertEquals("Find the items, then /event submit: 1/" + goal + " - 1:12", bar(round));
        round.targets().forEach(target -> round.submit(ALEX, "Alex", target));
        assertEquals("Goal reached! Reward when the event ends - 1:12", bar(round));
    }

    @Test
    void huntOnTheScreenPointsAtTheButton() {
        for (Round round : rounds(EventType.SCAVENGER_HUNT)) {
            int goal = round.targets().size();
            assertTrue(goal > 1);
            assertEquals("Find these " + goal + " items and hand them in here", EventText.screenTask(round));
        }
        assertEquals("One of each is taken. Renamed or enchanted items only count in your hand.", EventText.HAND_IN_RULES);
        assertEquals("Hold or carry the items and use /event submit. One of each is taken. "
                + "Renamed or enchanted items only count in your hand.", EventText.how(EventType.SCAVENGER_HUNT));
    }

    @Test
    void craftListAlwaysHoldsThePotionFromTheExplanation() {
        for (Round round : rounds(EventType.PRECISION_CRAFT)) {
            assertTrue(round.targets().contains(RoundContent.BREW_TARGET));
            assertEquals("Craft or brew the 5 items on the list", EventText.task(round));
        }
        Round round = round(EventType.PRECISION_CRAFT);
        round.craft(ALEX, "Alex", RoundContent.BREW_TARGET);
        assertEquals("Craft or brew the list: 1/5 - 1:12", bar(round));
    }

    @Test
    void bountyCountsEachListedMobOnce() {
        Round round = round(EventType.VARIETY_MOB_BOUNTY);
        assertEquals("Defeat the 4 mobs on the list", EventText.task(round));
        assertTrue(EventText.how(round.type()).startsWith("Each mob on the list counts once."));
        round.kill(ALEX, "Alex", round.targets().getFirst());
        round.kill(ALEX, "Alex", round.targets().getFirst());
        round.kill(ALEX, "Alex", "minecraft:cow");
        assertEquals("Defeat the mobs on the list: 1/4 - 1:12", bar(round));
    }

    @Test
    void fishingPointsMatchTheScoring() {
        Round round = round(EventType.FISHING_DERBY);
        int fish = round.fish(ALEX, "Alex", 0, 0, 0, 0, 0, false);
        assertEquals(0, round.fish(ALEX, "Alex", 0, 0, 0, 0, 0, false));
        int treasure = round.fish(ALEX, "Alex", 1, 0, 0, 0, 0, true);
        assertEquals(fish + " points per catch, " + treasure + " for treasure. Move or look around between catches.",
                EventText.how(round.type()));
        assertEquals("Catch fish: score 50 points", EventText.task(round));
        assertEquals("Catch fish: 20/50 points - 1:12", bar(round));
    }

    @Test
    void catchPointsMatchTheScoring() {
        Round round = round(EventType.TYPE_CATCH_CONTEST);
        String type = round.targets().getFirst();
        int plain = round.capture(ALEX, "Alex", "cobblemon:one", Set.of(type), 0, false);
        assertEquals(0, round.capture(ALEX, "Alex", "cobblemon:one", Set.of(type), 0, false));
        assertTrue(EventText.how(round.type()).startsWith("Each species counts once: " + plain + " points, more for"));
        String activity = "Catch " + Presentation.targetName(type) + "-type Pokémon: ";
        assertEquals(activity + "score 20 points", EventText.task(round));
        assertEquals(activity + "10/20 points - 1:12", bar(round));
        assertTrue(round.capture(ALEX, "Alex", "cobblemon:two", Set.of(type), 186, true) > plain);
        assertEquals("Goal reached! Reward when the event ends - 1:12", bar(round));
    }

    @Test
    void battlePointsMatchTheScoring() {
        Round round = round(EventType.BATTLE_BLITZ);
        int even = round.battle(ALEX, "Alex", 50, 50);
        int most = round.battle(ALEX, "Alex", 1, 100);
        assertTrue(EventText.how(round.type())
                .startsWith(even + " points per win, up to " + (most - even) + " more against a higher level."));
        assertEquals("Win battles: score 25 points", EventText.task(round));
        assertEquals("Win battles: 20/25 points - 1:12", bar(round));
    }

    @Test
    void harvestPointsMatchTheScoring() {
        Round round = round(EventType.APRICORN_HARVEST);
        int points = round.harvest(ALEX, "Alex");
        assertTrue(EventText.how(round.type()).startsWith(Presentation.points(points) + " for each"));
        assertEquals("Harvest apricorns or berries: score 20 points", EventText.task(round));
        assertEquals("Harvest apricorns or berries: 1/20 points - 1:12", bar(round));
    }

    @Test
    void configuredGoalsReachThePlayer() {
        Round round = new Round(EventType.FISHING_DERBY, "atm10", 0, END, new Random(1), 1);
        assertEquals("Catch fish: score 1 point", EventText.task(round));
        assertEquals("Catch fish: 0/1 points - 1:12", bar(round));
    }

    @ParameterizedTest
    @EnumSource(EventType.class)
    void everyTypeIsShortAndComplete(EventType type) {
        for (Round round : rounds(type)) {
            assertTrue(type == EventType.TRIVIA || EventText.task(round).length() <= SUBTITLE, EventText.task(round));
            assertTrue(bar(round).length() <= BAR, bar(round));
            assertFalse(EventText.task(round).contains("\n") || bar(round).contains("\n"));
        }
        assertTrue(EventText.how(type).endsWith("."));
        assertTrue(EventText.about(type).endsWith("."));
        assertFalse(EventText.how(type).contains("\n") || EventText.about(type).contains("\n"));
    }

    @Test
    void goalUnitsNameWhatIsCounted() {
        assertEquals("answer", EventText.goalUnit(EventType.TRIVIA));
        assertEquals("answer", EventText.goalUnit(EventType.WORD_SCRAMBLE));
        assertEquals("items", EventText.goalUnit(EventType.SCAVENGER_HUNT));
        assertEquals("items", EventText.goalUnit(EventType.PRECISION_CRAFT));
        assertEquals("mobs", EventText.goalUnit(EventType.VARIETY_MOB_BOUNTY));
        for (String type : Config.defaults().goals().keySet()) {
            assertEquals("points", EventText.goalUnit(EventType.parse(type).orElseThrow()));
        }
    }

    @ParameterizedTest
    @CsvSource({"0, 0 seconds", "1000, 1 second", "60000, 1 minute", "90000, 90 seconds", "119000, 119 seconds",
            "120000, 2 minutes", "150000, 2 minutes 30 seconds", "181000, 3 minutes 1 second", "600000, 10 minutes"})
    void lengthReadsLikeASentence(long millis, String expected) {
        assertEquals(expected, EventText.length(millis));
    }

    @Test
    void rewardListsOnlyWhatIsPaid() {
        Map<String, Integer> items = new LinkedHashMap<>();
        items.put("minecraft:diamond", 1);
        items.put("minecraft:experience_bottle", 8);
        items.put("missingmod:nugget", 3);
        items.put("minecraft:golden_carrot", 8);
        Reward reward = new Reward(1_500, 100, items);
        String paid = "1x Diamond, 8x Bottle o' Enchanting, 8x Golden Carrot";

        assertEquals("1,500 coins, 100 XP, " + paid, EventText.reward(reward, mod -> true));
        assertEquals("1,500 coins, " + paid, EventText.reward(reward, "simpleeconomy"::equals));
        assertEquals("100 XP, " + paid, EventText.reward(reward, "betterleveling"::equals));
        assertEquals(paid, EventText.reward(reward, mod -> false));
        assertEquals("1 coin", EventText.reward(new Reward(1, 0, Map.of()), mod -> true));
    }

    @Test
    void payableKeepsOnlyWhatIsPaidInOrder() {
        Map<String, Integer> items = new LinkedHashMap<>();
        items.put("minecraft:golden_carrot", 8);
        items.put("missingmod:nugget", 3);
        items.put("minecraft:diamond", 1);
        Reward reward = new Reward(1_500, 100, items);
        Map<String, Integer> registered = Map.of("minecraft:golden_carrot", 8, "minecraft:diamond", 1);

        Reward all = EventText.payable(reward, mod -> true);
        assertEquals(new Reward(1_500, 100, registered), all);
        assertEquals(List.of("minecraft:golden_carrot", "minecraft:diamond"), List.copyOf(all.items().keySet()));
        assertEquals(new Reward(1_500, 0, registered), EventText.payable(reward, "simpleeconomy"::equals));
        assertEquals(new Reward(0, 100, registered), EventText.payable(reward, "betterleveling"::equals));
        assertEquals(new Reward(0, 0, registered), EventText.payable(reward, mod -> false));
        assertEquals(Reward.NONE, EventText.payable(new Reward(50, 50, Map.of("missingmod:nugget", 1)), mod -> false));
    }

    @Test
    void emptyRewardsPromiseNothing() {
        assertEquals("", EventText.reward(Reward.NONE, mod -> true));
        assertEquals("", EventText.reward(new Reward(50, 50, Map.of("missingmod:nugget", 1)), mod -> false));
    }
}
