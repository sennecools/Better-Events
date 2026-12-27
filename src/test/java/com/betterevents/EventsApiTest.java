package com.betterevents;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EventsApiTest {
    private static final long START = 1_000_000;
    private static final UUID ALEX = new UUID(0, 1);
    private static final UUID STEVE = new UUID(0, 2);
    private static final Predicate<String> EVERY_MOD = mod -> true;
    private static final Predicate<String> NO_MOD = mod -> false;
    private static final Config.Table REWARDS = new Config.Table(
            new Config.Reward(150, 100, Map.of("minecraft:clock", 1)),
            new Config.Reward(300, 150, Map.of("minecraft:clock", 3)),
            new Config.Reward(50, 50, Map.of("minecraft:golden_carrot", 8)),
            new Config.Reward(100, 50, Map.of("minecraft:experience_bottle", 8)));
    private static final String COMMUNITY = "Community goal (100 points)=100 coins, 50 XP, 8x Bottle o' Enchanting";

    private long now = START;
    private Controller controller = controller(config(100, REWARDS), 7);

    private static Config config(int communityGoal, Config.Table rewards) {
        return new Config("shared", 30, 10, 90, 2, communityGoal, 15, "", Config.defaults().goals(),
                Map.of("shared", rewards));
    }

    private Controller controller(Config config, long seed) {
        Controller.Host host = (Controller.Host) Proxy.newProxyInstance(Controller.Host.class.getClassLoader(),
                new Class<?>[]{Controller.Host.class}, (proxy, method, arguments) -> switch (method.getName()) {
                    case "now" -> now;
                    case "tps" -> 20.0;
                    case "players" -> 2;
                    case "available", "real" -> true;
                    default -> null;
                });
        return new Controller(null, config, host, new Random(seed));
    }

    private Round start(EventType type) {
        assertEquals(Controller.Start.STARTED, controller.start(type));
        return controller.current();
    }

    private JsonObject snapshot(UUID player) {
        return EventsApi.snapshot(controller, player, EVERY_MOD);
    }

    private static String text(JsonObject json, String key) {
        return json.get(key).getAsString();
    }

    private static List<String> rows(JsonObject json, String key, String value) {
        List<String> rows = new ArrayList<>();
        JsonArray array = json.getAsJsonArray(key);
        array.forEach(row -> rows.add(text(row.getAsJsonObject(), "name") + "=" + text(row.getAsJsonObject(), value)));
        return rows;
    }

    @AfterEach
    void clearTheSharedFilter() {
        BetterEvents.publishChatFilter(AnswerFilter.NONE);
    }

    @Test
    void wordRoundTellsWhatToDoAndWhatItPays() {
        Round round = start(EventType.WORD_SCRAMBLE);
        now += 18_000;
        JsonObject json = snapshot(ALEX);

        assertEquals("word_scramble", text(json, "id"));
        assertEquals(Long.toString(START), text(json, "round"));
        assertEquals("Word Scramble", text(json, "title"));
        assertEquals(72, json.get("remaining").getAsLong());
        assertEquals(90, json.get("duration").getAsLong());
        assertEquals(EventText.task(round), text(json, "task"));
        assertTrue(text(json, "how").contains("answer box"));
        assertEquals(Presentation.instructions(round), text(json, "objective"));
        assertEquals(0, json.get("score").getAsInt());
        assertEquals(1, json.get("goal").getAsInt());
        assertEquals(0, json.get("progress").getAsInt());
        assertEquals("answer", text(json, "goalUnit"));
        assertFalse(json.get("reached").getAsBoolean());
        assertTrue(json.get("canAnswer").getAsBoolean());
        assertFalse(json.get("canSubmit").getAsBoolean());
        assertEquals("150 coins, 100 XP, 1x Clock", text(json, "reward"));
        assertEquals(List.of("Right answer=150 coins, 100 XP, 1x Clock", COMMUNITY), rows(json, "rewards", "value"));
        for (String absent : List.of("rank", "answer", "steps", "partReward", "next", "lastTitle", "lastAnswer")) {
            assertFalse(json.has(absent), absent);
        }
    }

    @Test
    void everyTryIsVisibleOnlyToThePlayerWhoMadeIt() {
        Round round = start(EventType.WORD_SCRAMBLE);
        round.answer(ALEX, "Alex", "no idea");
        assertEquals("{\"result\":\"wrong\",\"count\":1}", snapshot(ALEX).get("answer").toString());
        round.answer(ALEX, "Alex", "no idea");
        JsonObject wrong = snapshot(ALEX);
        assertEquals("{\"result\":\"wrong\",\"count\":2}", wrong.get("answer").toString());
        assertTrue(wrong.get("canAnswer").getAsBoolean());
        assertFalse(wrong.has("rank"));
        assertTrue(wrong.getAsJsonArray("top").isEmpty());

        round.answer(ALEX, "Alex", round.solution());
        JsonObject right = snapshot(ALEX);
        assertEquals("{\"result\":\"right\",\"count\":3}", right.get("answer").toString());
        assertFalse(right.get("canAnswer").getAsBoolean());
        assertTrue(right.get("reached").getAsBoolean());
        assertEquals(1, right.get("progress").getAsInt());
        assertEquals(1, right.get("rank").getAsInt());
        assertEquals(List.of("Alex=" + round.score(ALEX)), rows(right, "top", "value"));

        round.answer(ALEX, "Alex", round.solution());
        assertEquals("{\"result\":\"already\",\"count\":4}", snapshot(ALEX).get("answer").toString());
        assertFalse(snapshot(STEVE).has("answer"));
        assertTrue(snapshot(STEVE).get("canAnswer").getAsBoolean());
    }

    @Test
    void aRunningQuizNeverShowsItsSolution() {
        for (int seed = 0; seed < 40; seed++) {
            controller = controller(config(100, REWARDS), seed);
            Round round = start(EventType.WORD_SCRAMBLE);
            round.answer(ALEX, "Alex", round.solution());
            String word = round.solution().toLowerCase(Locale.ROOT);
            for (UUID player : List.of(ALEX, STEVE)) {
                String shown = snapshot(player) + String.join("\n", EventCommands.status(controller, player));
                assertFalse(shown.toLowerCase(Locale.ROOT).contains(word), shown);
            }
            controller.stop();
            String status = String.join("\n", EventCommands.status(controller, ALEX));
            assertFalse(status.toLowerCase(Locale.ROOT).contains(word), status);
        }
    }

    @Test
    void theLastSolutionIsShownOnlyWhileIdle() {
        Round quiz = start(EventType.TRIVIA);
        quiz.answer(ALEX, "Alex", quiz.solution());
        controller.stop();
        JsonObject idle = snapshot(STEVE);
        assertEquals(quiz.solution(), text(idle, "lastAnswer"));
        assertEquals("Trivia", text(idle, "lastTitle"));
        assertEquals(List.of("Alex=" + quiz.score(ALEX)), rows(idle, "lastTop", "value"));

        start(EventType.WORD_SCRAMBLE);
        assertFalse(snapshot(STEVE).has("lastAnswer"));
        assertEquals("Trivia", text(snapshot(STEVE), "lastTitle"));
        controller.stop();

        start(EventType.SCAVENGER_HUNT);
        controller.stop();
        assertFalse(snapshot(STEVE).has("lastAnswer"));
    }

    @Test
    void answersCloseWhenTheTimeIsOver() {
        Round round = start(EventType.TRIVIA);
        now = round.endMillis();

        assertFalse(snapshot(ALEX).get("canAnswer").getAsBoolean());
        assertEquals(0, snapshot(ALEX).get("remaining").getAsLong());
    }

    @Test
    void listEventShowsItsChecklistInOrder() {
        Round round = start(EventType.SCAVENGER_HUNT);
        String found = round.targets().get(1);
        round.submit(ALEX, "Alex", found);
        JsonObject json = snapshot(ALEX);

        assertEquals(round.targets().stream()
                .map(target -> Presentation.targetName(target) + "=" + target.equals(found)).toList(), rows(json, "steps", "done"));
        assertEquals(round.targets().size(), json.get("goal").getAsInt());
        assertEquals(1, json.get("progress").getAsInt());
        assertEquals("items", text(json, "goalUnit"));
        assertEquals(EventText.how(EventType.SCAVENGER_HUNT), text(json, "how"));
        assertTrue(json.get("canSubmit").getAsBoolean());
        assertFalse(json.get("canAnswer").getAsBoolean());
        assertEquals("300 coins, 150 XP, 3x Clock", text(json, "reward"));
        assertEquals("50 coins, 50 XP, 8x Golden Carrot", text(json, "partReward"));
        assertEquals(List.of("Reach the goal=300 coins, 150 XP, 3x Clock", "Take part=50 coins, 50 XP, 8x Golden Carrot",
                COMMUNITY), rows(json, "rewards", "value"));

        round.targets().forEach(target -> round.submit(ALEX, "Alex", target));
        assertTrue(snapshot(ALEX).get("reached").getAsBoolean());
        assertFalse(snapshot(STEVE).get("reached").getAsBoolean());
    }

    @Test
    void pointsEventCountsTowardsItsGoal() {
        Round round = start(EventType.FISHING_DERBY);
        round.fish(ALEX, "Alex", 0, 0, 0, 0, 0, true);
        JsonObject json = snapshot(ALEX);

        assertEquals(controller.activeConfig().pointsGoal(EventType.FISHING_DERBY), json.get("goal").getAsInt());
        assertEquals(round.score(ALEX), json.get("progress").getAsInt());
        assertEquals("points", text(json, "goalUnit"));
        assertFalse(json.has("steps"));
        assertFalse(json.has("answer"));
    }

    @Test
    void idleTabNamesTheNextEventAndEveryKind() {
        JsonObject json = snapshot(ALEX);

        assertEquals(30 * 60, json.get("next").getAsLong());
        assertFalse(json.get("canSubmit").getAsBoolean());
        List<EventType> kinds = List.of(EventType.SCAVENGER_HUNT, EventType.FISHING_DERBY, EventType.TRIVIA, EventType.WORD_SCRAMBLE);
        assertEquals(kinds.stream().map(type -> Presentation.displayName(type) + "=" + type.id()).toList(), rows(json, "types", "id"));
        assertEquals(kinds.stream().map(type -> Presentation.displayName(type) + "=" + EventText.about(type)).toList(),
                rows(json, "types", "about"));
        assertEquals(List.of("Word Scramble and Trivia=150 coins, 100 XP, 1x Clock",
                "Other events: reach the goal=300 coins, 150 XP, 3x Clock",
                "Other events: take part=50 coins, 50 XP, 8x Golden Carrot", COMMUNITY), rows(json, "rewards", "value"));
        for (String live : List.of("title", "id", "round", "task", "goal", "canAnswer", "reward", "lastTitle", "lastTop", "lastAnswer")) {
            assertFalse(json.has(live), live);
        }
    }

    @Test
    void onlyRewardsThatCanBePaidArePromised() {
        assertEquals(List.of("Word Scramble and Trivia=1x Clock", "Other events: reach the goal=3x Clock",
                        "Other events: take part=8x Golden Carrot", "Community goal (100 points)=8x Bottle o' Enchanting"),
                rows(EventsApi.snapshot(controller, ALEX, NO_MOD), "rewards", "value"));
        assertEquals("Word Scramble and Trivia=100 XP, 1x Clock",
                rows(EventsApi.snapshot(controller, ALEX, "betterleveling"::equals), "rewards", "value").getFirst());

        Config.Reward missing = new Config.Reward(0, 0, Map.of("missing:item", 1));
        controller = controller(config(100, new Config.Table(REWARDS.quiz(), missing, Config.Reward.NONE, missing)), 7);
        assertEquals(List.of("Word Scramble and Trivia=150 coins, 100 XP, 1x Clock"), rows(snapshot(ALEX), "rewards", "value"));
    }

    @Test
    void aReloadDoesNotChangeWhatTheRunningEventPromises() {
        start(EventType.TRIVIA);
        controller.reload(config(0, new Config.Table(Config.Reward.NONE, Config.Reward.NONE, Config.Reward.NONE, Config.Reward.NONE)));
        assertEquals(List.of("Right answer=150 coins, 100 XP, 1x Clock", COMMUNITY), rows(snapshot(ALEX), "rewards", "value"));

        controller.stop();
        assertTrue(snapshot(ALEX).getAsJsonArray("rewards").isEmpty());
    }

    @Test
    void statusTellsTheSameInChat() {
        Round round = start(EventType.SCAVENGER_HUNT);
        String found = round.targets().getFirst();
        round.submit(ALEX, "Alex", found);
        List<String> running = EventCommands.status(controller, ALEX);
        String progress = running.stream().filter(line -> line.startsWith("Your progress: ")).findFirst().orElseThrow();

        assertTrue(running.contains(Presentation.instructions(round)));
        assertTrue(running.contains("Reward: 3x Clock"), running::toString);
        assertTrue(running.contains("For taking part only: 8x Golden Carrot"), running::toString);
        assertTrue(progress.startsWith("Your progress: 1/" + round.goal() + " items. Still to do: "), progress);
        assertFalse(progress.contains(Presentation.targetName(found)), progress);
        assertTrue(progress.contains(Presentation.targetName(round.targets().getLast())), progress);

        round.targets().forEach(target -> round.submit(ALEX, "Alex", target));
        assertTrue(EventCommands.status(controller, ALEX).contains("Goal reached! Reward when the event ends."));

        controller.stop();
        assertTrue(EventCommands.status(controller, ALEX).contains("  Trivia: " + EventText.about(EventType.TRIVIA)));
    }

    @Test
    void nothingRunsWithoutAServerOrBetterUi() {
        assertNull(EventsApi.snapshot(null));
        assertEquals("closed", EventsApi.answer(null, "creeper"));
        assertFalse(BetterUi.openEvents(null));
    }

    // Better-UI 3.3.0 and 3.4.0 look these up by name on the exact class.
    @Test
    void olderBetterUiStillFindsEverythingItReads() throws ReflectiveOperationException {
        declares(BetterEvents.class, Controller.class, "controller");
        declares(Controller.class, Round.class, "current");
        declares(Controller.class, Round.class, "last");
        declares(Controller.class, Config.class, "config");
        declares(Controller.class, boolean.class, "allowed", EventType.class);
        declares(Controller.class, long.class, "now");
        declares(Controller.class, long.class, "nextStart");
        declares(Round.class, EventType.class, "type");
        declares(Round.class, long.class, "endMillis");
        declares(Round.class, List.class, "standings");
        assertSame(int.class, Round.class.getMethod("score", UUID.class).getReturnType());
        assertSame(int.class, Round.class.getMethod("rank", UUID.class).getReturnType());
        declares(Round.Entry.class, String.class, "name");
        declares(Round.Entry.class, int.class, "points");
        declares(EventType.class, String.class, "id");
        declares(Presentation.class, String.class, "instructions", Round.class);
        declares(Presentation.class, String.class, "displayName", EventType.class);
        assertSame(boolean.class, Cobblemon.class.getMethod("available", EventType.class).getReturnType());
        declares(Config.class, Config.Table.class, "activeRewards");
        declares(Config.class, int.class, "communityGoal");
        for (String tier : List.of("first", "second", "third", "participation", "communityGoal")) {
            declares(Config.Table.class, Config.Reward.class, tier);
        }
        declares(Config.Reward.class, long.class, "coins");
        declares(Config.Reward.class, long.class, "xp");
        declares(Config.Reward.class, Map.class, "items");

        Class<?> host = Class.forName("com.betterevents.Controller$ServerHost");
        assertTrue(Controller.class.getDeclaredField("host").getType().isAssignableFrom(host));
        assertSame(Presentation.class, host.getDeclaredField("presentation").getType());
        assertSame(Set.class, Presentation.class.getDeclaredField("hidden").getType());
    }

    private static void declares(Class<?> owner, Class<?> result, String name, Class<?>... parameters)
            throws NoSuchMethodException {
        assertSame(result, owner.getDeclaredMethod(name, parameters).getReturnType(), owner.getSimpleName() + "." + name);
    }
}
