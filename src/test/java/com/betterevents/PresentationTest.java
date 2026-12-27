package com.betterevents;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Random;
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

    private static Round round() {
        return round(EventType.APRICORN_HARVEST, 20);
    }

    private static Round round(EventType type, int pointsGoal) {
        return new Round(type, PROFILE, 0, 100_000, new Random(1), pointsGoal);
    }

    private static Config config() {
        Config defaults = Config.defaults();
        Config.Reward full = new Config.Reward(150, 100, Map.of());
        return new Config(defaults.profile(), defaults.intervalMinutes(), defaults.eventDurationMinutes(),
            defaults.quizDurationSeconds(), defaults.minPlayers(), defaults.communityGoal(), defaults.minTps(), "",
            defaults.goals(), Map.of(defaults.profile(),
                new Config.Table(full, full, Config.Reward.NONE, Config.Reward.NONE)));
    }

    @Test
    void displayNameIsTitleCase() {
        assertEquals("Variety Mob Bounty", Presentation.displayName(EventType.VARIETY_MOB_BOUNTY));
        assertEquals("Trivia", Presentation.displayName(EventType.TRIVIA));
    }

    @Test
    void instructionsListReadableTargets() {
        for (EventType type : List.of(EventType.SCAVENGER_HUNT, EventType.PRECISION_CRAFT, EventType.VARIETY_MOB_BOUNTY)) {
            Round round = round(type, 1);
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
            + " Everyone who reaches 20 points wins the same reward.", Presentation.instructions(round()));
        assertTrue(Presentation.instructions(round(EventType.WORD_SCRAMBLE, 1))
            .endsWith("Everyone who gets it right wins the same reward."));
    }

    @ParameterizedTest
    @EnumSource(EventType.class)
    void startAndJoinMessagesTellTheWholeEvent(EventType type) {
        Round round = round(type, 20);
        String reward = EventText.reward(config().goalReward(type), mod -> true);
        assertFalse(reward.isEmpty());
        String start = Presentation.announcement(round, config(), false, 0, mod -> true).getString();
        String join = Presentation.announcement(round, config(), true, 28_000, mod -> true).getString();
        for (String message : List.of(start, join)) {
            assertTrue(message.contains(Presentation.displayName(type)));
            assertTrue(message.contains(Presentation.assignment(round)));
            assertTrue(message.contains(EventText.how(type)));
            assertTrue(message.contains(" wins " + reward + "."));
            assertTrue(message.endsWith("[Open event]"));
        }
        assertTrue(start.contains("has started!"));
        assertTrue(start.contains("Lasts " + EventText.length(100_000) + "."));
        assertTrue(join.contains("is running!"));
        assertTrue(join.contains("1:12 left."));
    }

    @Test
    void messageWithoutARewardMakesNoPromise() {
        String message = Presentation.announcement(round(), config(), false, 0, mod -> false).getString();
        assertFalse(message.contains("Everyone who"));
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
            Round round = new Round(EventType.WORD_SCRAMBLE, PROFILE, 0, 100_000, new Random(seed), 1);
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
    void feedbackShowsProgressToTheGoal() {
        Round round = round(EventType.APRICORN_HARVEST, 2);
        String unit = EventText.goalUnit(EventType.APRICORN_HARVEST);
        assertEquals("+1 point  1/2 " + unit, Presentation.feedbackText(round, ALEX, round.harvest(ALEX, "Alex")));
        assertEquals("+1 point  2/2 " + unit + "  Goal reached!",
            Presentation.feedbackText(round, ALEX, round.harvest(ALEX, "Alex")));
    }

    @Test
    void outcomeCountsEveryoneWhoReachedTheGoal() {
        Round harvest = round(EventType.APRICORN_HARVEST, 2);
        assertEquals("Nobody scored this time.", Presentation.outcome(harvest));
        harvest.harvest(ALEX, "Alex");
        assertEquals("Nobody reached the goal this time.", Presentation.outcome(harvest));
        harvest.harvest(ALEX, "Alex");
        assertEquals("1 player reached the goal.", Presentation.outcome(harvest));

        Round word = round(EventType.WORD_SCRAMBLE, 1);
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
