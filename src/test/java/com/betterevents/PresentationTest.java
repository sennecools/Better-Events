package com.betterevents;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.OptionalInt;
import java.util.Random;
import java.util.UUID;
import net.minecraft.world.BossEvent;
import org.junit.jupiter.api.Test;

class PresentationTest {
    private static final String PROFILE = "allthemons";
    private static final UUID ALEX = new UUID(0, 1);

    private static Round round() {
        return new Round(EventType.APRICORN_HARVEST, PROFILE, 0, 100_000, new Random(1));
    }

    @Test
    void displayNameIsTitleCase() {
        assertEquals("Variety Mob Bounty", Presentation.displayName(EventType.VARIETY_MOB_BOUNTY));
        assertEquals("Trivia", Presentation.displayName(EventType.TRIVIA));
    }

    @Test
    void instructionsListReadableTargets() {
        Round round = new Round(EventType.SCAVENGER_HUNT, PROFILE, 0, 100_000, new Random(1));
        String instructions = Presentation.instructions(round);
        assertTrue(instructions.startsWith(round.prompt() + "\n"));
        for (String target : round.targets()) {
            assertTrue(instructions.contains(Presentation.targetName(target)));
        }
        assertEquals("Raw Gold", Presentation.targetName("minecraft:raw_gold"));
        assertEquals("Potion of Healing II", Presentation.targetName("minecraft:strong_healing"));
        assertEquals(round().prompt(), Presentation.instructions(round()));
    }

    @Test
    void longPromptsStayOutOfTheSubtitle() {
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
    void barShowsUnrankedUntilThePlayerScores() {
        Round round = round();
        assertEquals("Apricorn Harvest | 1:40 | Unranked | 0 points", Presentation.barText(round, ALEX, 0));
        int points = round.harvest(ALEX, "Alex");
        assertTrue(points > 0);
        assertEquals("Apricorn Harvest | 0:40 | #1 | " + Presentation.points(points),
            Presentation.barText(round, ALEX, 60_000));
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
