package com.betterevents;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.BossEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class PresentationTest {
    private static final String PROFILE = "allthemons";
    private static final UUID ALEX = new UUID(0, 1);
    private static final UUID SAM = new UUID(0, 2);

    private static Round round() {
        return round(EventType.APRICORN_HARVEST);
    }

    private static Round round(EventType type) {
        return new Round(type, PROFILE, 0, 100_000, new Random(1));
    }

    private static int score(Round round, UUID id, String name) {
        return switch (round.type()) {
            case TRIVIA, WORD_SCRAMBLE -> {
                assertEquals(Round.Verdict.RIGHT, round.answer(id, name, round.solution()));
                yield round.score(id);
            }
            case SCAVENGER_HUNT -> round.submit(id, name, round.targets().getFirst());
            case PRECISION_CRAFT -> round.craft(id, name, round.targets().getFirst());
            case VARIETY_MOB_BOUNTY -> round.kill(id, name, round.targets().getFirst());
            case FISHING_DERBY -> round.fish(id, name, 0, 64, 0, 0, 0, false);
            case TYPE_CATCH_CONTEST ->
                round.capture(id, name, "cobblemon:magikarp", Set.of(round.targets().getFirst()), 0, false);
            case BATTLE_BLITZ -> round.battle(id, name, 10, 10);
            case APRICORN_HARVEST -> round.harvest(id, name);
        };
    }

    private static Config config() {
        Config defaults = Config.defaults();
        Config.Reward full = new Config.Reward(150, 100, Map.of());
        return new Config(defaults.profile(), defaults.intervalMinutes(), defaults.eventDurationMinutes(),
            defaults.quizDurationSeconds(), defaults.minPlayers(), defaults.communityGoal(), defaults.minTps(), "",
            Map.of(defaults.profile(), new Config.Table(full, full, new Config.Reward(25, 25, Map.of()),
                Config.Reward.NONE, new Config.Reward(500, 250, Map.of()), new Config.Reward(300, 150, Map.of()),
                Config.Reward.NONE)));
    }

    @Test
    void displayNameIsTitleCase() {
        assertEquals("Variety Mob Bounty", Presentation.displayName(EventType.VARIETY_MOB_BOUNTY));
        assertEquals("Trivia", Presentation.displayName(EventType.TRIVIA));
    }

    @Test
    void instructionsListReadableTargets() {
        for (EventType type : List.of(EventType.SCAVENGER_HUNT, EventType.PRECISION_CRAFT, EventType.VARIETY_MOB_BOUNTY)) {
            Round round = round(type);
            String instructions = Presentation.instructions(round);
            assertTrue(instructions.startsWith(EventText.task(round) + "\n"));
            for (String target : round.targets()) {
                assertTrue(instructions.contains(Presentation.targetName(target)));
            }
            assertTrue(instructions.endsWith("Everyone who finishes the list wins the same reward."));
        }
        assertEquals("Raw Gold", Presentation.targetName("minecraft:raw_gold"));
        assertEquals("Potion of Healing II", Presentation.targetName("minecraft:strong_healing"));
    }

    @Test
    void instructionsSayHowToTakePartAndWhoWins() {
        assertEquals(EventText.task(round()) + "\n" + EventText.how(EventType.APRICORN_HARVEST)
            + " Prizes for 1st, 2nd and 3rd. Everyone else who scores gets a little something.",
            Presentation.instructions(round(), Config.defaults(), mod -> true));
        assertTrue(Presentation.instructions(round(), config(), mod -> true)
            .endsWith("Prizes for 1st and 2nd. Scorers in 4th place or lower get a small reward."));
        assertTrue(Presentation.instructions(round(), config(), mod -> false).endsWith("No prizes this round."));
        assertTrue(Presentation.instructions(round(EventType.WORD_SCRAMBLE))
            .endsWith("Everyone who gets it right wins the same reward."));
    }

    @ParameterizedTest
    @EnumSource(EventType.class)
    void startAndJoinMessagesTellTheWholeEvent(EventType type) {
        Round round = round(type);
        List<String> rewards = type.mode() == EventType.Mode.RANKING ? EventText.prizes(config(), mod -> true)
            : List.of(" wins " + EventText.reward(config().goalReward(type), mod -> true) + ".");
        assertFalse(rewards.isEmpty());
        String start = Presentation.announcement(round, config(), false, 0, mod -> true).getString();
        String join = Presentation.announcement(round, config(), true, 28_000, mod -> true).getString();
        for (String message : List.of(start, join)) {
            assertTrue(message.contains(Presentation.displayName(type)));
            assertTrue(message.contains(Presentation.assignment(round)));
            assertTrue(message.contains(EventText.how(type)));
            for (String reward : rewards) {
                assertTrue(message.contains(reward), message);
            }
            assertTrue(message.endsWith("[Open event]"));
        }
        assertTrue(start.contains("has started!"));
        assertTrue(start.contains("Lasts " + EventText.length(100_000) + "."));
        assertTrue(join.contains("is running!"));
        assertTrue(join.contains("1:12 left."));
    }

    @ParameterizedTest
    @EnumSource(EventType.class)
    void messageWithoutARewardMakesNoPromise(EventType type) {
        String message = Presentation.announcement(round(type), config(), false, 0, mod -> false).getString();
        assertFalse(message.contains("Everyone"), message);
        assertFalse(message.contains("1st place"), message);
    }

    @ParameterizedTest
    @EnumSource(EventType.class)
    void rankingTextsNeverSpeakOfAGoal(EventType type) {
        Round round = round(type);
        List<String> texts = new ArrayList<>(List.of(Presentation.outcome(round)));
        int points = score(round, ALEX, "Alex");
        assertTrue(points > 0);
        texts.addAll(List.of(Presentation.announcement(round, config(), false, 0, mod -> true).getString(),
            Presentation.announcement(round, config(), true, 1_000, mod -> true).getString(),
            Presentation.instructions(round), Presentation.feedbackText(round, ALEX, points),
            Presentation.outcome(round), Presentation.results(round, config(), mod -> true).getString()));
        if (type.mode() == EventType.Mode.RANKING) {
            for (String text : texts) {
                String lower = text.toLowerCase(Locale.ROOT);
                for (String wrong : List.of("goal", "reach", "until you have", "/50")) {
                    assertFalse(lower.contains(wrong), text);
                }
            }
        }
    }

    @Test
    void messageButtonOpensTheEvent() {
        Component message = Presentation.announcement(round(), config(), false, 0, mod -> true);
        ClickEvent click = message.getSiblings().getLast().getStyle().getClickEvent();
        assertEquals(ClickEvent.Action.RUN_COMMAND, click.getAction());
        assertEquals("/event", click.getValue());
    }

    @Test
    void joinersWaitTwoSecondsForTheLoadingScreen() {
        assertFalse(Presentation.loaded(10_000, 10_000));
        assertFalse(Presentation.loaded(10_000, 11_999));
        assertTrue(Presentation.loaded(10_000, 12_000));
    }

    @Test
    void theWordIsNeverInTheTextsOfItsRound() {
        for (int seed = 0; seed < 50; seed++) {
            Round round = new Round(EventType.WORD_SCRAMBLE, PROFILE, 0, 100_000, new Random(seed));
            assertEquals(Round.Verdict.RIGHT, round.answer(ALEX, "Alex", round.solution()));
            String texts = String.join("\n",
                Presentation.announcement(round, config(), true, 1_000, mod -> true).getString(),
                Presentation.instructions(round), Presentation.feedbackText(round, ALEX, 10), Presentation.outcome(round));
            assertFalse(texts.toLowerCase(Locale.ROOT).contains(round.solution().toLowerCase(Locale.ROOT)), texts);
        }
    }

    @Test
    void longTasksStayOutOfTheSubtitle() {
        assertEquals("What is 2 + 2?", Presentation.subtitle("What is 2 + 2?"));
        assertEquals("See chat for details", Presentation.subtitle("x".repeat(46)));
    }

    @Test
    void countdownRoundsUpAndNeverGoesNegative() {
        assertEquals("1:30", Presentation.countdown(90_000));
        assertEquals("0:01", Presentation.countdown(1));
        assertEquals("0:00", Presentation.countdown(0));
        assertEquals("0:00", Presentation.countdown(-5_000));
        assertEquals("75:00", Presentation.countdown(4_500_000));
    }

    @Test
    void feedbackShowsProgressThroughTheList() {
        Round round = round(EventType.SCAVENGER_HUNT);
        int size = round.targets().size();
        for (int found = 1; found <= size; found++) {
            int points = round.submit(ALEX, "Alex", round.targets().get(found - 1));
            assertEquals("+" + Presentation.points(points) + "  " + found + "/" + size + " items"
                + (found == size ? "  Goal reached!" : ""), Presentation.feedbackText(round, ALEX, points));
        }
    }

    @Test
    void feedbackInARankingShowsPointsAndPlace() {
        Round round = round();
        round.harvest(SAM, "Sam");
        round.harvest(SAM, "Sam");
        assertEquals("+1 point  1 point, 2nd place",
            Presentation.feedbackText(round, ALEX, round.harvest(ALEX, "Alex")));
        round.harvest(ALEX, "Alex");
        assertEquals("+1 point  3 points, 1st place",
            Presentation.feedbackText(round, ALEX, round.harvest(ALEX, "Alex")));
    }

    @Test
    void resultsOfARankingShowThePrizeOfEachPlace() {
        Round round = round();
        for (int player = 1; player <= 4; player++) {
            for (int i = player; i <= 4; i++) {
                round.harvest(new UUID(0, player), "P" + player);
            }
        }
        assertEquals("""
            [Events] Apricorn Harvest is over! 4 players scored.
             #1 P1 - 4 points - 500 coins, 250 XP
             #2 P2 - 3 points - 300 coins, 150 XP
             #3 P3 - 2 points""", Presentation.results(round, config(), mod -> true).getString());
        assertFalse(Presentation.results(round, config(), mod -> false).getString().contains("coins"));
    }

    @Test
    void resultsOfAQuizShowNoPrizes() {
        Round round = round(EventType.WORD_SCRAMBLE);
        int points = score(round, ALEX, "Alex");
        assertEquals("[Events] Word Scramble is over! 1 player got it right.\n #1 Alex - " + Presentation.points(points),
            Presentation.results(round, config(), mod -> true).getString());
    }

    @Test
    void outcomeCountsScorersOrEveryoneWhoReachedTheGoal() {
        Round harvest = round();
        assertEquals("Nobody scored this time.", Presentation.outcome(harvest));
        harvest.harvest(ALEX, "Alex");
        assertEquals("1 player scored.", Presentation.outcome(harvest));
        harvest.harvest(SAM, "Sam");
        assertEquals("2 players scored.", Presentation.outcome(harvest));

        Round hunt = round(EventType.SCAVENGER_HUNT);
        assertEquals("Nobody scored this time.", Presentation.outcome(hunt));
        hunt.submit(ALEX, "Alex", hunt.targets().getFirst());
        assertEquals("Nobody reached the goal this time.", Presentation.outcome(hunt));
        hunt.targets().forEach(target -> hunt.submit(ALEX, "Alex", target));
        assertEquals("1 player reached the goal.", Presentation.outcome(hunt));

        Round word = round(EventType.WORD_SCRAMBLE);
        for (int player = 1; player <= 4; player++) {
            word.answer(new UUID(0, player), "P" + player, word.solution());
        }
        assertEquals("4 players got it right.", Presentation.outcome(word));
    }

    @Test
    void progressIsClampedToTheRound() {
        assertEquals(1.0F, Presentation.progress(round(), -1_000));
        assertEquals(0.5F, Presentation.progress(round(), 50_000));
        assertEquals(0.0F, Presentation.progress(round(), 200_000));
    }

    @Test
    void colorTurnsYellowThenRed() {
        assertEquals(BossEvent.BossBarColor.GREEN, Presentation.color(round(), 74_000));
        assertEquals(BossEvent.BossBarColor.YELLOW, Presentation.color(round(), 75_000));
        assertEquals(BossEvent.BossBarColor.RED, Presentation.color(round(), 90_000));
    }

    @Test
    void cuesFireOncePerSecondInTheFinalTen() {
        assertEquals(OptionalInt.empty(), Presentation.cue(10_001, 11));
        assertEquals(OptionalInt.of(10), Presentation.cue(10_000, 11));
        assertEquals(OptionalInt.empty(), Presentation.cue(9_500, 10));
        assertEquals(OptionalInt.of(8), Presentation.cue(7_900, 10));
        assertEquals(OptionalInt.empty(), Presentation.cue(0, 1));
    }

    @Test
    void podiumHoldsTheTopThree() {
        Round round = round();
        assertTrue(Presentation.podium(round).isEmpty());
        for (int player = 1; player <= 4; player++) {
            for (int i = 0; i < player; i++) {
                round.harvest(new UUID(0, player), "P" + player);
            }
        }
        assertEquals(round.standings().subList(0, 3), Presentation.podium(round));
        assertEquals("P4", Presentation.podium(round).getFirst().name());
    }
}
