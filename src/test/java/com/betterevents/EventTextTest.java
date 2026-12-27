package com.betterevents;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.betterevents.Config.Reward;
import java.util.ArrayList;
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
    private static final UUID BLAIR = new UUID(0, 2);
    private static final long END = 90_000;
    private static final int SUBTITLE = 45;
    private static final int BAR = 95;

    private static String profile(EventType type) {
        return List.of("atm10", "allthemons").stream().filter(type::allowed).findFirst().orElseThrow();
    }

    private static Round round(EventType type, long seed) {
        return new Round(type, profile(type), 0, END, new Random(seed));
    }

    private static Round round(EventType type) {
        return round(type, 1);
    }

    private static List<Round> rounds(EventType type) {
        return LongStream.range(0, 200).mapToObj(seed -> round(type, seed)).toList();
    }

    private static Config config(Reward first, Reward second, Reward third, Reward participation) {
        Reward other = new Reward(999, 0, Map.of());
        return new Config("shared", 120, 10, 90, 2, 100, 17, "", Map.of("shared",
                new Config.Table(other, other, participation, other, first, second, third)));
    }

    private static Reward coins(int amount) {
        return new Reward(amount, 0, Map.of());
    }

    private static UUID harvest(Round round, int player, int points) {
        UUID id = new UUID(1, player);
        for (int i = 0; i < points; i++) {
            round.harvest(id, "Player" + player);
        }
        return id;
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
        assertEquals(fish + " points per catch, " + treasure + " for treasure. Move or look around between catches. "
                + EventText.TIE_RULE, EventText.how(round.type()));
        assertEquals("Catch fish. Most points when the time is up wins.", EventText.task(round));
        assertEquals("Catch fish: 20 points, 1st place - 1:12", bar(round));
    }

    @Test
    void catchPointsMatchTheScoring() {
        Round round = round(EventType.TYPE_CATCH_CONTEST);
        String type = round.targets().getFirst();
        int plain = round.capture(ALEX, "Alex", "cobblemon:one", Set.of(type), 0, false);
        assertEquals(0, round.capture(ALEX, "Alex", "cobblemon:one", Set.of(type), 0, false));
        assertTrue(EventText.how(round.type()).startsWith("Each species counts once: " + plain + " points, more for"));
        String activity = "Catch " + Presentation.targetName(type) + "-type Pokémon";
        assertEquals(activity + ". Most points when the time is up wins.", EventText.task(round));
        assertEquals(activity + ": 10 points, 1st place - 1:12", bar(round));
        assertTrue(round.capture(ALEX, "Alex", "cobblemon:two", Set.of(type), 186, true) > plain);
        assertEquals(activity + ": " + round.score(ALEX) + " points, 1st place - 1:12", bar(round));
    }

    @Test
    void battlePointsMatchTheScoring() {
        Round round = round(EventType.BATTLE_BLITZ);
        int even = round.battle(ALEX, "Alex", 50, 50);
        int most = round.battle(ALEX, "Alex", 1, 100);
        assertTrue(EventText.how(round.type())
                .startsWith(even + " points per win, up to " + (most - even) + " more against a higher level."));
        assertEquals("Win battles. Most points when the time is up wins.", EventText.task(round));
        assertEquals("Win battles: 20 points, 1st place - 1:12", bar(round));
    }

    @Test
    void harvestPointsMatchTheScoring() {
        Round round = round(EventType.APRICORN_HARVEST);
        int points = round.harvest(ALEX, "Alex");
        assertTrue(EventText.how(round.type()).startsWith(Presentation.points(points) + " for each"));
        assertEquals("Harvest apricorns or berries. Most points when the time is up wins.", EventText.task(round));
        assertEquals("Harvest apricorns or berries: 1 point, 1st place - 1:12", bar(round));
    }

    @ParameterizedTest
    @CsvSource({"1, 1st", "2, 2nd", "3, 3rd", "4, 4th", "10, 10th", "11, 11th", "12, 12th", "13, 13th", "21, 21st",
            "22, 22nd", "23, 23rd", "101, 101st", "111, 111th", "112, 112th", "113, 113th"})
    void ordinalsReadLikeEnglish(int place, String expected) {
        assertEquals(expected, EventText.ordinal(place));
    }

    @Test
    void standingFollowsPointsAndTheTieRule() {
        Round round = round(EventType.APRICORN_HARVEST);
        assertEquals("no points yet", EventText.standing(round, ALEX));
        assertEquals("Harvest apricorns or berries: no points yet - 1:12", bar(round));
        round.harvest(BLAIR, "Blair");
        assertEquals("no points yet", EventText.standing(round, ALEX));
        round.harvest(ALEX, "Alex");
        assertEquals("1 point, 1st place", EventText.standing(round, BLAIR));
        assertEquals("1 point, 2nd place", EventText.standing(round, ALEX));
        round.harvest(ALEX, "Alex");
        assertEquals("2 points, 1st place", EventText.standing(round, ALEX));
        assertEquals("1 point, 2nd place", EventText.standing(round, BLAIR));
    }

    @Test
    void prizesListEveryPlaceAndTheSmallReward() {
        Config config = config(new Reward(500, 250, Map.of("minecraft:diamond", 5)), new Reward(300, 150, Map.of()),
                coins(150), coins(25));
        assertEquals(List.of("1st place: 500 coins, 250 XP, 5x Diamond", "2nd place: 300 coins, 150 XP",
                "3rd place: 150 coins", "Everyone else who scores: 25 coins"), EventText.prizes(config, mod -> true));
    }

    @Test
    void prizesLeaveOutWhatPaysNothing() {
        Config config = config(coins(500), Reward.NONE, new Reward(0, 0, Map.of("minecraft:diamond", 1)), coins(25));
        assertEquals(List.of("1st place: 500 coins", "3rd place: 1x Diamond", "Everyone else who scores: 25 coins"),
                EventText.prizes(config, mod -> true));
        assertEquals(List.of("3rd place: 1x Diamond"), EventText.prizes(config, mod -> false));
        assertEquals(List.of(), EventText.prizes(config(Reward.NONE, Reward.NONE, Reward.NONE, Reward.NONE), mod -> true));
    }

    @Test
    void ownResultNamesPlacePointsAndReward() {
        Config config = config(coins(500), coins(300), coins(150), coins(25));
        Round round = round(EventType.APRICORN_HARVEST);
        UUID first = harvest(round, 1, 120);
        UUID second = harvest(round, 2, 60);
        UUID third = harvest(round, 3, 12);
        UUID fourth = harvest(round, 4, 12);
        UUID fifth = harvest(round, 5, 1);
        assertEquals("You came 1st with 120 points. Your reward: 500 coins",
                EventText.ownResult(config, round, first, mod -> true));
        assertEquals("You came 2nd with 60 points. Your reward: 300 coins",
                EventText.ownResult(config, round, second, mod -> true));
        assertEquals("You came 3rd with 12 points. Your reward: 150 coins",
                EventText.ownResult(config, round, third, mod -> true));
        assertEquals("You came 4th with 12 points. Your reward: 25 coins",
                EventText.ownResult(config, round, fourth, mod -> true));
        assertEquals("You came 5th with 1 point. Your reward: 25 coins",
                EventText.ownResult(config, round, fifth, mod -> true));
        assertEquals("You came 4th with 12 points.", EventText.ownResult(config, round, fourth, mod -> false));
    }

    @ParameterizedTest
    @EnumSource(EventType.class)
    void onlyPointsEventsHaveTheirOwnHeadline(EventType type) {
        boolean ranking = type.mode() == EventType.Mode.RANKING;
        for (Round round : rounds(type)) {
            String expected = ranking ? "Most points when the time is up wins" : EventText.task(round);
            assertEquals(expected, EventText.headline(round));
            assertTrue(!ranking || EventText.headline(round).length() <= SUBTITLE);
        }
        assertEquals(ranking, EventText.how(type).endsWith(EventText.TIE_RULE));
    }

    @ParameterizedTest
    @EnumSource(EventType.class)
    void pointsEventsNeverMentionAGoal(EventType type) {
        if (type.mode() != EventType.Mode.RANKING) {
            return;
        }
        Config config = config(coins(500), coins(300), coins(150), coins(25));
        for (Round round : rounds(type)) {
            List<String> texts = new ArrayList<>(List.of(EventText.task(round), EventText.headline(round), bar(round),
                    EventText.how(type), EventText.about(type), EventText.standing(round, ALEX)));
            texts.addAll(EventText.prizes(config, mod -> true));
            score(round);
            texts.addAll(List.of(bar(round), EventText.standing(round, ALEX),
                    EventText.ownResult(config, round, ALEX, mod -> true)));
            String all = String.join("\n", texts).toLowerCase(Locale.ROOT);
            for (String wrong : List.of("goal", "reach", "until you have", "/50")) {
                assertFalse(all.contains(wrong), all);
            }
        }
    }

    private static void score(Round round) {
        int points = switch (round.type()) {
            case FISHING_DERBY -> round.fish(ALEX, "Alex", 0, 0, 0, 0, 0, false);
            case TYPE_CATCH_CONTEST -> round.capture(ALEX, "Alex", "cobblemon:one", Set.copyOf(round.targets()), 0, false);
            case BATTLE_BLITZ -> round.battle(ALEX, "Alex", 50, 50);
            case APRICORN_HARVEST -> round.harvest(ALEX, "Alex");
            default -> throw new IllegalArgumentException(round.type() + " is not a points event");
        };
        assertTrue(points > 0);
    }

    @ParameterizedTest
    @EnumSource(EventType.class)
    void everyTypeIsShortAndComplete(EventType type) {
        for (Round round : rounds(type)) {
            String headline = EventText.headline(round);
            assertTrue(type == EventType.TRIVIA || headline.length() <= SUBTITLE, headline);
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
        for (EventType type : EventType.values()) {
            assertEquals(type.mode() == EventType.Mode.RANKING, EventText.goalUnit(type).equals("points"));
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
