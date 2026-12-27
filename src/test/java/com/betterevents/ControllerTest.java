package com.betterevents;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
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
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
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
    private static final int QUIZ_SECONDS = 90;
    private static final long QUIZ = QUIZ_SECONDS * 1_000;
    private static final UUID ALEX = new UUID(0, 1);
    private static final UUID STEVE = new UUID(0, 2);

    private final FakeHost host = new FakeHost();
    private final CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
    @TempDir
    private Path folder;
    private Controller controller;

    private static Config config(String profile, int interval, int goal) {
        return new Config(profile, interval, EVENT, QUIZ_SECONDS, 2, goal, 15, "",
                Config.defaults().rewards());
    }

    private static CommandSourceStack console(int permissionLevel) {
        return new CommandSourceStack(CommandSource.NULL, Vec3.ZERO, Vec2.ZERO, null, permissionLevel, "test",
                Component.literal("test"), null, null);
    }

    private static CommandSourceStack recorder(List<String> lines) {
        CommandSource source = new CommandSource() {
            @Override
            public void sendSystemMessage(Component message) {
                lines.add(message.getString());
            }

            @Override
            public boolean acceptsSuccess() {
                return true;
            }

            @Override
            public boolean acceptsFailure() {
                return true;
            }

            @Override
            public boolean shouldInformAdmins() {
                return false;
            }
        };
        return new CommandSourceStack(source, Vec3.ZERO, Vec2.ZERO, null, 2, "test", Component.literal("test"), null, null);
    }

    private static EventType playable(boolean flash) {
        return Arrays.stream(EventType.values())
                .filter(type -> type.allowed("shared") && type.flash() == flash)
                .findFirst().orElseThrow();
    }

    @BeforeEach
    void create() {
        controller = new Controller(null, config("shared", INTERVAL, 100), host, new Random(7));
        EventCommands.register(dispatcher, () -> controller, folder);
    }

    @AfterEach
    void clearTheSharedFilter() {
        BetterEvents.publishChatFilter(AnswerFilter.NONE);
    }

    private void advance(long millis) {
        host.now += millis;
        controller.tick();
    }

    private int run(String command) throws CommandSyntaxException {
        return dispatcher.execute(command, console(2));
    }

    private String output(String command) throws CommandSyntaxException {
        List<String> lines = new ArrayList<>();
        dispatcher.execute(command, recorder(lines));
        return String.join("\n", lines);
    }

    private Controller.Submission answer(UUID player, String text) {
        return controller.answer(null, player, "Player " + player, text);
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
    void quizzesLastSecondsAndOtherEventsMinutes() {
        for (EventType type : EventType.values()) {
            if (type.allowed("shared")) {
                controller.start(type);
                Round round = controller.current();
                assertEquals(type.flash() ? QUIZ : EVENT * MINUTE, round.endMillis() - round.startMillis(), type.id());
                controller.stop();
            }
        }
    }

    @Test
    void paysOnceWhenTimeRunsOut() {
        controller.start(playable(true));
        advance(QUIZ - 1);
        assertEquals(List.of("start", "tick"), host.calls);
        advance(1);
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

        assertNull(controller.current());
        assertEquals(List.of("start", "pay", "clear", "clear"), host.calls);
    }

    @Test
    void shutdownPaysByTheRulesTheEventStartedWith() {
        Config started = controller.config();
        controller.start(EventType.SCAVENGER_HUNT);
        Round round = controller.current();
        controller.award(null, current -> current.submit(ALEX, "Alex", current.targets().getFirst()));
        controller.reload(config("shared", 60, 5));
        controller.close();

        assertSame(round, host.paidRound);
        assertSame(started, host.paidWith);
        assertTrue(host.paidRound.score(ALEX) > 0);
    }

    @Test
    void shutdownStopsHidingChatEvenWhenThePayoutFails() {
        host.payFails = true;
        controller.start(EventType.WORD_SCRAMBLE);
        String word = controller.current().solution();
        assertTrue(BetterEvents.hideChat(word));

        controller.close();
        assertFalse(BetterEvents.hideChat(word));
        assertEquals(List.of("start", "pay", "clear"), host.calls);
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
        host.now += QUIZ;
        controller.award(null, round -> {
            throw new AssertionError("time is up");
        });
    }

    @Test
    void everyRightAnswerScoresTheSameOnce() {
        controller.start(EventType.WORD_SCRAMBLE);
        String word = controller.current().solution();

        assertEquals(Controller.Submission.WRONG, answer(ALEX, "no idea"));
        assertEquals(List.of(), host.feedback);
        assertEquals(Controller.Submission.RIGHT, answer(ALEX, word));
        assertEquals(Controller.Submission.ALREADY, answer(ALEX, word));
        assertEquals(Controller.Submission.RIGHT, answer(STEVE, word.toUpperCase(Locale.ROOT)));

        int points = controller.current().score(ALEX);
        assertTrue(points > 0);
        assertEquals(points, controller.current().score(STEVE));
        assertEquals(List.of(points, points), host.feedback);
    }

    @Test
    void answersAreClosedOutsideARunningQuiz() {
        assertEquals(Controller.Submission.CLOSED, answer(ALEX, "creeper"));
        controller.start(EventType.SCAVENGER_HUNT);
        assertEquals(Controller.Submission.CLOSED, answer(ALEX, "creeper"));
        controller.stop();

        controller.start(EventType.WORD_SCRAMBLE);
        Round round = controller.current();
        host.real = false;
        assertEquals(Controller.Submission.CLOSED, answer(ALEX, round.solution()));
        host.real = true;
        host.now = round.endMillis();
        assertEquals(Controller.Submission.CLOSED, answer(ALEX, round.solution()));
        assertEquals(0, round.score(ALEX));
        assertNull(round.lastAttempt(ALEX));
        assertEquals(List.of(), host.feedback);
    }

    @Test
    void hidesTheAnswerFromTheStartMessageUntilTheEventIsSettled() {
        List<Boolean> hiddenAtStart = new ArrayList<>();
        host.onStart = () -> hiddenAtStart.add(BetterEvents.hideChat(controller.current().solution()));
        controller.start(EventType.WORD_SCRAMBLE);
        Round round = controller.current();
        assertEquals(List.of(true), hiddenAtStart);
        assertTrue(BetterEvents.hideChat("Is it " + round.solution() + "?"));
        assertTrue(CompletableFuture.supplyAsync(() -> BetterEvents.hideChat(round.solution())).join());
        assertFalse(BetterEvents.hideChat("good morning"));
        assertFalse(BetterEvents.hideChat(null));

        host.now = round.endMillis();
        assertTrue(BetterEvents.hideChat(round.solution()));
        controller.tick();
        assertFalse(BetterEvents.hideChat(round.solution()));
    }

    @Test
    void hidesNothingDuringOtherEvents() {
        controller.start(EventType.SCAVENGER_HUNT);

        assertFalse(BetterEvents.hideChat(controller.current().targets().getFirst()));
        assertFalse(BetterEvents.hideChat("creeper"));
    }

    @Test
    void everyLoginReachesTheHostSoWaitingRewardsAreDelivered() {
        controller.joined(null);
        controller.start(playable(false));
        controller.joined(null);
        controller.stop();
        controller.joined(null);

        assertEquals(List.of("join", "start", "join", "pay", "finish", "join"), host.calls);
    }

    @Test
    void fakePlayersNeverJoin() {
        host.real = false;
        controller.joined(null);

        assertEquals(List.of(), host.calls);
    }

    @Test
    void aFailedDeliveryDoesNotBreakTheLogin() {
        host.joinFails = true;

        assertDoesNotThrow(() -> controller.joined(null));
        assertEquals(List.of("join"), host.calls);
    }

    @Test
    void reloadKeepsTheRunningEventUnchanged() {
        EventType type = EventType.FISHING_DERBY;
        Config started = controller.config();
        Config replacement = new Config("atm10", 60, 5, 30, 2, 5, 15, "", started.rewards());
        controller.start(type);
        Round round = controller.current();
        long begin = host.now;

        controller.reload(replacement);
        assertSame(started, controller.activeConfig());
        assertSame(started, controller.config());
        advance(EVENT * MINUTE - 1);
        assertSame(round, controller.current());
        advance(1);

        assertNull(controller.current());
        assertSame(started, host.paidWith);
        assertSame(started, host.finishedWith);
        assertSame(replacement, controller.activeConfig());
        assertSame(replacement, controller.config());
        assertEquals(begin + 60 * MINUTE, controller.nextStart());

        controller.start(type);
        assertEquals(5 * MINUTE, controller.current().endMillis() - controller.current().startMillis());
        controller.stop();
        assertSame(replacement, host.paidWith);
    }

    @Test
    void lastConfigStaysTheOneTheEventWasPaidWith() {
        Config started = controller.config();
        Config duringTheEvent = config("shared", 60, 5);
        Config afterTheEvent = config("shared", 45, 7);
        assertNull(controller.last());
        assertNull(controller.lastConfig());

        controller.start(EventType.FISHING_DERBY);
        Round round = controller.current();
        controller.reload(duringTheEvent);
        assertNull(controller.lastConfig());
        host.onPay = () -> assertSame(started, controller.lastConfig());
        controller.stop();
        assertSame(started, host.paidWith);
        assertSame(started, controller.lastConfig());

        controller.reload(afterTheEvent);
        assertSame(afterTheEvent, controller.activeConfig());
        assertSame(started, controller.lastConfig());

        controller.start(EventType.TRIVIA);
        assertSame(round, controller.last());
        assertSame(started, controller.lastConfig());
        host.onPay = () -> assertSame(afterTheEvent, controller.lastConfig());
        controller.stop();
        assertSame(afterTheEvent, controller.lastConfig());
    }

    @Test
    void statusShowsTheLastResultUntilTheNextEvent() throws CommandSyntaxException {
        assertTrue(output("event status").contains("30:00"));

        controller.start(EventType.SCAVENGER_HUNT);
        controller.award(null, current -> current.submit(ALEX, "Alex", current.targets().getFirst()));
        String running = output("event status");
        assertTrue(running.contains("Scavenger Hunt"), running);
        assertTrue(running.contains("10:00"), running);
        assertTrue(running.contains("Alex"), running);
        assertEquals(running, output("event"));

        controller.stop();
        String ended = output("event status");
        assertTrue(ended.contains("Scavenger Hunt"), ended);
        assertTrue(ended.contains("Alex"), ended);

        controller.start(EventType.TRIVIA);
        assertFalse(output("event status").contains("Alex"));
    }

    @Test
    void statusNeverShowsTheSolution() throws CommandSyntaxException {
        controller.start(EventType.WORD_SCRAMBLE);
        String word = controller.current().solution().toLowerCase(Locale.ROOT);
        answer(ALEX, word);
        String running = output("event status");
        controller.stop();
        String ended = output("event status");

        for (String shown : List.of(running, ended)) {
            assertTrue(shown.contains("Word Scramble"), shown);
            assertFalse(shown.toLowerCase(Locale.ROOT).contains(word), shown);
        }
    }

    @Test
    void statusHidesADisabledCommunityGoal() throws CommandSyntaxException {
        controller.start(EventType.SCAVENGER_HUNT);
        assertTrue(output("event status").contains("Community goal"));
        controller.stop();

        controller.reload(config("shared", INTERVAL, 0));
        controller.start(EventType.SCAVENGER_HUNT);
        assertFalse(output("event status").contains("Community goal"));
    }

    @Test
    void statusFitsTheModeOfEveryEvent() {
        for (String profile : Config.defaults().rewards().keySet()) {
            controller.reload(config(profile, INTERVAL, 100));
            for (EventType type : EventType.values()) {
                if (!type.allowed(profile)) {
                    continue;
                }
                controller.start(type);
                String shown = String.join("\n", EventCommands.status(controller, ALEX));
                switch (type.mode()) {
                    case RANKING -> {
                        assertTrue(shown.contains("You have no points yet. You need 1 point more for 1st place."), shown);
                        assertNoGoal(shown);
                    }
                    case FINISH -> {
                        assertTrue(shown.contains("Your progress: 0/"), shown);
                        assertTrue(shown.contains("Still to do: "), shown);
                        assertTrue(shown.contains("Community goal: 0/100"), shown);
                    }
                    case ANSWER -> {
                        assertTrue(shown.contains("You do not have the right answer yet."), shown);
                        assertTrue(shown.contains("Community goal: 0/100"), shown);
                    }
                }
                controller.stop();
            }
        }
    }

    @Test
    void rankingStatusShowsPrizesOwnPlaceAndWhatTheNextPlaceNeeds() {
        controller.start(EventType.FISHING_DERBY);
        Round round = controller.current();
        for (int cast = 0; cast < 4; cast++) {
            round.fish(ALEX, "Alex", cast, 64, 0, 0, 0, true);
        }
        round.fish(STEVE, "Steve", 0, 64, 0, 0, 0, false);

        List<String> leader = EventCommands.status(controller, ALEX);
        List<String> second = EventCommands.status(controller, STEVE);
        List<String> console = EventCommands.status(controller, null);

        assertTrue(leader.contains("You have 60 points, 1st place."), leader.toString());
        assertTrue(second.contains("You have 5 points, 2nd place. You need 56 points more for 1st place."), second.toString());
        assertTrue(console.stream().noneMatch(line -> line.startsWith("You have ")), console.toString());
        for (List<String> lines : List.of(leader, second, console)) {
            for (String prize : List.of("1st place: ", "2nd place: ", "3rd place: ", "Everyone else who scores: ")) {
                assertEquals(1, lines.stream().filter(line -> line.startsWith(prize)).count(), lines.toString());
            }
            assertNoGoal(String.join("\n", lines));
        }
    }

    @Test
    void sixthPlaceIsNamedOnceWhileARankingEventRuns() {
        UUID sixth = new UUID(0, 6);
        controller.start(EventType.FISHING_DERBY);
        for (int player = 1; player <= 6; player++) {
            controller.current().fish(new UUID(0, player), "Player " + player, 0, 64, 0, 0, 0, false);
        }
        List<String> running = EventCommands.status(controller, sixth);
        assertTrue(running.contains("You have 5 points, 6th place. You need 1 point more for 5th place."), running.toString());
        assertTrue(running.contains("  5. Player 5: 5 points"), running.toString());
        assertTrue(running.stream().noneMatch(line -> line.startsWith("  You are ")), running.toString());

        controller.stop();
        List<String> ended = EventCommands.status(controller, sixth);
        assertTrue(ended.contains("  You are 6 with 5 points"), ended.toString());
    }

    @Test
    void sixthPlaceKeepsItsOwnLineInAListEvent() {
        UUID sixth = new UUID(0, 6);
        controller.start(EventType.SCAVENGER_HUNT);
        Round round = controller.current();
        for (int player = 1; player <= 6; player++) {
            round.submit(new UUID(0, player), "Player " + player, round.targets().getFirst());
        }
        String own = "  You are 6 with " + Presentation.points(round.score(sixth));

        List<String> running = EventCommands.status(controller, sixth);
        assertTrue(running.contains(own), running.toString());
        controller.stop();
        List<String> ended = EventCommands.status(controller, sixth);
        assertTrue(ended.contains(own), ended.toString());
    }

    private static void assertNoGoal(String shown) {
        for (String word : List.of("goal", "reward:", "for taking part only", "until you have", "everyone who reaches")) {
            assertFalse(shown.toLowerCase(Locale.ROOT).contains(word), shown);
        }
        assertFalse(shown.matches("(?s).*\\d+/\\d+.*"), shown);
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
        Path file = folder.resolve("betterevents-settings.json");
        Files.writeString(file, "{ broken");
        assertEquals(0, run("event reload"));
        assertEquals(100, controller.config().communityGoal());

        Files.writeString(file, "{\"communityGoal\": 42}");
        assertEquals(1, run("event reload"));
        assertEquals(42, controller.config().communityGoal());
    }

    @Test
    void reloadCommandNamesTheFileItReads() throws IOException, CommandSyntaxException {
        Files.writeString(folder.resolve("betterevents-settings.json"), "{\"communityGoal\": 42}");
        Files.writeString(folder.resolve("betterevents.json"), "{\"communityGoal\": 7}");

        assertTrue(output("event reload").contains("betterevents-settings.json"));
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
        private boolean joinFails;
        private Set<EventType> available = EnumSet.allOf(EventType.class);
        private Runnable onStart = () -> {
        };
        private Runnable onPay = () -> {
        };
        private Round paidRound;
        private Config paidWith;
        private Config finishedWith;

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
        public void joined(ServerPlayer player) {
            calls.add("join");
            if (joinFails) {
                throw new IllegalStateException("delivery failed on purpose");
            }
        }

        @Override
        public void started(Round round, Config config) {
            calls.add("start");
            onStart.run();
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
            paidRound = round;
            paidWith = config;
            onPay.run();
            if (payFails) {
                throw new IllegalStateException("payout failed on purpose");
            }
        }

        @Override
        public void finished(Round round, Config config) {
            calls.add("finish");
            finishedWith = config;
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
