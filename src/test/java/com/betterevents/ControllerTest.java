package com.betterevents;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ControllerTest {
    private static final long MINUTE = 60_000;
    private static final int INTERVAL = 30;
    private static final int EVENT = 10;
    private static final int FLASH = 2;
    private static final UUID ALEX = new UUID(0, 1);

    private final FakeHost host = new FakeHost();
    private final CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
    @TempDir
    private Path folder;
    private Controller controller;

    private static Config config(String profile, int interval, int goal) {
        return new Config(profile, interval, EVENT, FLASH, 2, goal, 15, "", Config.defaults().rewards());
    }

    private static CommandSourceStack console(int permissionLevel) {
        return new CommandSourceStack(CommandSource.NULL, Vec3.ZERO, Vec2.ZERO, null, permissionLevel, "test",
                Component.literal("test"), null, null);
    }

    private static EventType playable(boolean flash) {
        return Arrays.stream(EventType.values())
                .filter(type -> type.allowed("shared") && type.flash() == flash)
                .findFirst().orElseThrow();
    }

    @BeforeEach
    void create() {
        controller = new Controller(null, config("shared", INTERVAL, 100), host, new Random(7));
        EventCommands.register(dispatcher, () -> controller, folder.resolve("betterevents.json"));
    }

    private void advance(long millis) {
        host.now += millis;
        controller.tick();
    }

    private int run(String command) throws CommandSyntaxException {
        return dispatcher.execute(command, console(2));
    }

    @Test
    void startsAutomaticallyAfterTheInterval() {
        advance(INTERVAL * MINUTE - 1);
        assertNull(controller.current());

        advance(1);
        assertNotNull(controller.current());
        assertEquals(List.of("start"), host.calls);
    }

    @Test
    void countsTheIntervalFromTheStart() {
        advance(INTERVAL * MINUTE);
        long started = host.now;
        advance(EVENT * MINUTE);

        assertNull(controller.current());
        assertEquals(started + INTERVAL * MINUTE, controller.nextStart());
    }

    @Test
    void retriesWhenTooFewPlayersAreOnline() {
        host.players = 1;
        advance(INTERVAL * MINUTE);
        host.players = 2;
        advance(Scheduler.RETRY_MILLIS - 1);
        assertNull(controller.current());

        advance(1);
        assertNotNull(controller.current());
    }

    @Test
    void retriesWhenTpsIsLow() {
        host.tps = 14.9;
        advance(INTERVAL * MINUTE);
        assertNull(controller.current());

        host.tps = 15;
        advance(Scheduler.RETRY_MILLIS);
        assertNotNull(controller.current());
    }

    @Test
    void retriesWhenNothingIsAvailable() {
        host.available = Set.of();
        advance(INTERVAL * MINUTE);

        assertNull(controller.current());
        assertEquals(host.now + Scheduler.RETRY_MILLIS, controller.nextStart());
    }

    @Test
    void picksOnlyAllowedAndAvailableTypesWithoutRepeats() {
        Scheduler scheduler = new Scheduler(new Random(3), 0);
        for (String profile : Config.defaults().rewards().keySet()) {
            EventType previous = null;
            for (int i = 0; i < 100; i++) {
                EventType type = scheduler.pick(profile, candidate -> candidate != EventType.TRIVIA).orElseThrow();
                assertTrue(type.allowed(profile));
                assertNotEquals(EventType.TRIVIA, type);
                assertNotEquals(previous, type);
                scheduler.started(type, 0);
                previous = type;
            }
        }
    }

    @Test
    void repeatsTheOnlyAvailableType() {
        EventType only = playable(true);
        Scheduler scheduler = new Scheduler(new Random(3), 0);
        scheduler.started(only, 0);

        assertEquals(only, scheduler.pick("shared", only::equals).orElseThrow());
    }

    @Test
    void manualStartIgnoresPlayersButNotTps() {
        host.players = 0;
        host.tps = 10;
        assertEquals(Controller.Start.LOW_TPS, controller.start(playable(false)));

        host.tps = 20;
        assertEquals(Controller.Start.STARTED, controller.start(playable(false)));
    }

    @Test
    void neverOverlaps() {
        controller.start(playable(false));
        Round running = controller.current();

        assertEquals(Controller.Start.ALREADY_RUNNING, controller.start(playable(true)));
        assertSame(running, controller.current());
    }

    @Test
    void refusesTypesOutsideTheProfile() {
        for (String profile : Config.defaults().rewards().keySet()) {
            controller.reload(config(profile, INTERVAL, 100));
            for (EventType type : EventType.values()) {
                assertEquals(type.allowed(profile) ? Controller.Start.STARTED : Controller.Start.NOT_IN_PROFILE,
                        controller.start(type));
                controller.stop();
            }
        }
    }

    @Test
    void flashEventsUseTheirOwnDuration() {
        controller.start(playable(true));
        assertEquals(FLASH * MINUTE, controller.current().endMillis() - controller.current().startMillis());
        controller.stop();

        controller.start(playable(false));
        assertEquals(EVENT * MINUTE, controller.current().endMillis() - controller.current().startMillis());
    }

    @Test
    void paysOnceWhenTimeRunsOut() {
        controller.start(playable(true));
        advance(MINUTE);
        advance(MINUTE);
        advance(MINUTE);

        assertFalse(controller.stop());
        controller.close();
        assertEquals(List.of("start", "tick", "pay", "finish", "clear"), host.calls);
    }

    @Test
    void paysOnceWhenStopped() {
        controller.start(playable(true));

        assertTrue(controller.stop());
        assertFalse(controller.stop());
        assertEquals(List.of("start", "pay", "finish"), host.calls);
    }

    @Test
    void paysOnceOnShutdown() {
        controller.start(playable(true));
        controller.close();
        controller.close();

        assertEquals(List.of("start", "pay", "clear", "clear"), host.calls);
    }

    @Test
    void neverRetriesAFailedPayout() {
        host.payFails = true;
        controller.start(playable(true));

        assertTrue(controller.stop());
        assertFalse(controller.stop());
        assertEquals(List.of("start", "pay", "finish"), host.calls);
    }

    @Test
    void eventIsOverWhileItsRewardsArePaid() {
        controller.start(playable(true));
        host.onPay = () -> {
            assertNull(controller.current());
            assertFalse(controller.stop());
        };
        controller.stop();

        assertEquals(1, host.calls.stream().filter("pay"::equals).count());
    }

    @Test
    void awardsOnlyRealPlayersInARunningEvent() {
        controller.award(null, round -> {
            throw new AssertionError("no event is running");
        });
        controller.start(playable(true));
        controller.award(null, round -> 0);
        controller.award(null, round -> 4);
        assertEquals(List.of(4), host.feedback);

        host.real = false;
        controller.award(null, round -> {
            throw new AssertionError("fake players never score");
        });
        host.real = true;
        host.now += FLASH * MINUTE;
        controller.award(null, round -> {
            throw new AssertionError("time is up");
        });
    }

    @Test
    void reloadKeepsTheRunningEventUnchanged() {
        controller.start(playable(false));
        controller.reload(config("shared", 60, 5));
        assertEquals(100, controller.config().communityGoal());
        controller.stop();

        assertEquals(100, host.paidWith.communityGoal());
        assertEquals(5, controller.config().communityGoal());
        assertEquals(host.now + 60 * MINUTE, controller.nextStart());
    }

    @Test
    void statusShowsTheLastResultUntilTheNextEvent() {
        assertEquals(List.of("No event is running. Next attempt in 30:00."), EventCommands.status(controller, null));

        controller.start(EventType.SCAVENGER_HUNT);
        Round round = controller.current();
        controller.award(null, current -> current.submit(ALEX, "Alex", current.targets().getFirst()));
        int score = round.score(ALEX);
        assertTrue(score > 0);
        String ranked = "  1. Alex: " + Presentation.points(score);
        List<String> running = EventCommands.status(controller, ALEX);
        assertEquals("Scavenger Hunt, 10:00 left", running.getFirst());
        assertTrue(running.contains(Presentation.instructions(round)));
        assertTrue(running.contains("Community goal: " + round.total() + "/100"));
        assertEquals(ranked, running.getLast());

        controller.stop();
        List<String> ended = EventCommands.status(controller, ALEX);
        assertEquals("Last event: Scavenger Hunt, champion Alex.", ended.get(1));
        assertEquals(ranked, ended.get(2));

        controller.start(EventType.TRIVIA);
        assertTrue(EventCommands.status(controller, ALEX).stream().noneMatch(line -> line.contains("champion")));
    }

    @Test
    void statusHidesADisabledCommunityGoal() {
        controller.reload(config("shared", INTERVAL, 0));
        controller.start(playable(false));

        assertTrue(EventCommands.status(controller, null).stream().noneMatch(line -> line.contains("goal")));
    }

    @Test
    void startAndStopCommandsDriveTheEvent() throws CommandSyntaxException {
        String type = playable(false).id();

        assertEquals(0, run("event stop"));
        assertEquals(0, run("event start nonsense"));
        assertEquals(1, run("event start " + type));
        assertEquals(type, controller.current().type().id());
        assertEquals(0, run("event start " + type));
        assertEquals(1, run("event"));
        assertEquals(1, run("event status"));
        assertEquals(1, run("event stop"));
        assertNull(controller.current());
    }

    @Test
    void adminCommandsNeedOperatorLevelTwo() throws CommandSyntaxException {
        for (String command : List.of("event start trivia", "event stop", "event reload")) {
            assertThrows(CommandSyntaxException.class, () -> dispatcher.execute(command, console(1)));
        }
        assertEquals(1, dispatcher.execute("event status", console(0)));
    }

    @Test
    void personalCommandsNeedAPlayer() {
        for (String command : List.of("event submit", "event hide", "event show")) {
            assertThrows(CommandSyntaxException.class, () -> run(command));
        }
    }

    @Test
    void commandsFailCleanlyWithoutAController() {
        controller = null;

        assertThrows(CommandSyntaxException.class, () -> run("event status"));
    }

    @Test
    void startSuggestsOnlyTheProfile() {
        List<String> suggestions = dispatcher.getCompletionSuggestions(dispatcher.parse("event start ", console(2)))
                .join().getList().stream().map(suggestion -> suggestion.getText()).sorted().toList();

        assertEquals(Arrays.stream(EventType.values()).filter(type -> type.allowed("shared"))
                .map(EventType::id).sorted().toList(), suggestions);
    }

    @Test
    void reloadCommandKeepsTheOldConfigWhenTheFileIsBroken() throws IOException, CommandSyntaxException {
        Path file = folder.resolve("betterevents.json");
        Files.writeString(file, "{ broken");
        assertEquals(0, run("event reload"));
        assertEquals(100, controller.config().communityGoal());

        Files.writeString(file, "{\"communityGoal\": 42}");
        assertEquals(1, run("event reload"));
        assertEquals(42, controller.config().communityGoal());
    }

    private static final class FakeHost implements Controller.Host {
        private final List<String> calls = new ArrayList<>();
        private final List<Integer> feedback = new ArrayList<>();
        private long now = 1_000_000;
        private double tps = 20;
        private int players = 2;
        private boolean real = true;
        private boolean payFails;
        private Set<EventType> available = EnumSet.allOf(EventType.class);
        private Runnable onPay = () -> {
        };
        private Config paidWith;

        @Override
        public long now() {
            return now;
        }

        @Override
        public double tps() {
            return tps;
        }

        @Override
        public int players() {
            return players;
        }

        @Override
        public boolean available(EventType type) {
            return available.contains(type);
        }

        @Override
        public boolean real(ServerPlayer player) {
            return real;
        }

        @Override
        public void started(Round round, Config config) {
            calls.add("start");
        }

        @Override
        public void ticked(Round round, long now) {
            calls.add("tick");
        }

        @Override
        public void feedback(ServerPlayer player, int points) {
            feedback.add(points);
        }

        @Override
        public void pay(Round round, Config config) {
            calls.add("pay");
            paidWith = config;
            onPay.run();
            if (payFails) {
                throw new IllegalStateException("payout failed on purpose");
            }
        }

        @Override
        public void finished(Round round, Config config) {
            calls.add("finish");
        }

        @Override
        public void clear() {
            calls.add("clear");
        }

        @Override
        public void hide(UUID player) {
            calls.add("hide " + player);
        }

        @Override
        public void show(UUID player) {
            calls.add("show " + player);
        }
    }
}
