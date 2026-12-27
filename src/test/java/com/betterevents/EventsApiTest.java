package com.betterevents;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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
        return config("shared", communityGoal, rewards);
    }

    private static Config config(String profile, int communityGoal, Config.Table rewards) {
        return new Config(profile, 30, 10, 90, 2, communityGoal, 15, "", Config.defaults().goals(),
                Map.of(profile, rewards));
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

    private static List<JsonObject> objects(JsonObject json, String key) {
        List<JsonObject> objects = new ArrayList<>();
        json.getAsJsonArray(key).forEach(object -> objects.add(object.getAsJsonObject()));
        return objects;
    }

    private static boolean registered(String kind, ResourceLocation id) {
        return switch (kind) {
            case "item" -> BuiltInRegistries.ITEM.containsKey(id);
            case "entity" -> BuiltInRegistries.ENTITY_TYPE.containsKey(id);
            case "potion" -> BuiltInRegistries.POTION.containsKey(id);
            default -> false;
        };
    }

    private static Config.Reward itemKinds(int count, String... extra) {
        List<String> ids = new ArrayList<>(List.of(extra));
        ids.addAll(List.of("diamond", "clock", "emerald", "egg", "cake", "kelp", "vine", "bone", "stick").subList(0, count)
                .stream().map(name -> "minecraft:" + name).toList());
        Map<String, Integer> items = new LinkedHashMap<>();
        ids.forEach(id -> items.put(id, items.size() + 1));
        return new Config.Reward(0, 0, items);
    }

    private static Config.Reward reward(JsonObject parts) {
        Map<String, Integer> items = new LinkedHashMap<>();
        objects(parts, "items").forEach(item -> items.put(text(item, "id"), item.get("count").getAsInt()));
        return new Config.Reward(parts.has("coins") ? parts.get("coins").getAsLong() : 0,
                parts.has("xp") ? parts.get("xp").getAsLong() : 0, items);
    }

    private static String idOfLength(int length) {
        return "longmod:" + "a".repeat(length - "longmod:".length());
    }

    private String parts(Predicate<String> installed) {
        return objects(EventsApi.snapshot(controller, ALEX, installed), "rewards").getFirst().get("parts").toString();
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
    void onlyARunningHuntHasTextsForTheHandInButton() {
        controller = controller(config("atm10", 100, REWARDS), 7);
        List<JsonObject> others = new ArrayList<>(List.of(snapshot(ALEX)));
        for (EventType type : List.of(EventType.WORD_SCRAMBLE, EventType.TRIVIA, EventType.FISHING_DERBY,
                EventType.PRECISION_CRAFT, EventType.VARIETY_MOB_BOUNTY)) {
            start(type);
            others.add(snapshot(ALEX));
            controller.stop();
        }

        int goal = start(EventType.SCAVENGER_HUNT).targets().size();
        JsonObject hunt = snapshot(ALEX);
        assertEquals("Find these " + goal + " items and hand them in here", text(hunt, "screenTask"));
        assertEquals("One of each is taken. Renamed or enchanted items only count in your hand.", text(hunt, "screenHow"));
        assertEquals("Find the " + goal + " items, then use /event submit", text(hunt, "task"));
        assertEquals("Hold or carry the items and use /event submit. One of each is taken. "
                + "Renamed or enchanted items only count in your hand.", text(hunt, "how"));

        controller.stop();
        others.add(snapshot(ALEX));
        for (JsonObject other : others) {
            assertFalse(other.has("screenTask") || other.has("screenHow"), other::toString);
        }
    }

    @Test
    void everyStepSaysWhatToDraw() {
        Map<EventType, Set<String>> kinds = Map.of(EventType.SCAVENGER_HUNT, Set.of("item"),
                EventType.PRECISION_CRAFT, Set.of("item", "potion"), EventType.VARIETY_MOB_BOUNTY, Set.of("entity"));
        for (int seed = 0; seed < 40; seed++) {
            controller = controller(config("atm10", 100, REWARDS), seed);
            kinds.forEach((type, expected) -> {
                Round round = start(type);
                List<JsonObject> steps = objects(snapshot(ALEX), "steps");
                assertEquals(round.targets(), steps.stream().map(step -> text(step, "id")).toList());
                assertEquals(expected, Set.copyOf(steps.stream().map(step -> text(step, "kind")).toList()));
                for (JsonObject step : steps) {
                    ResourceLocation id = ResourceLocation.parse(text(step, "id"));
                    assertTrue(!id.getNamespace().equals("minecraft") || registered(text(step, "kind"), id), step::toString);
                    assertEquals(text(step, "id").equals(RoundContent.BREW_TARGET), text(step, "kind").equals("potion"));
                }
                controller.stop();
            });
        }
    }

    @Test
    void aStepWithoutASendableIdKeepsItsNameAndState() {
        String longest = idOfLength(128);
        JsonObject sent = EventsApi.step(EventType.SCAVENGER_HUNT, longest, true);
        assertEquals("item", text(sent, "kind"));
        assertEquals(longest, text(sent, "id"));

        for (String target : List.of(idOfLength(129), "longmod:Not An Id")) {
            JsonObject step = EventsApi.step(EventType.SCAVENGER_HUNT, target, true);
            assertEquals(Set.of("name", "done"), step.keySet());
            assertEquals(Presentation.targetName(target), text(step, "name"));
            assertTrue(step.get("done").getAsBoolean());
        }
    }

    @Test
    void theCommunityTotalMayPassItsGoal() {
        controller = controller(config(20, REWARDS), 7);
        assertFalse(snapshot(STEVE).has("community"));
        Round round = start(EventType.FISHING_DERBY);
        assertEquals("{\"points\":0,\"goal\":20}", snapshot(STEVE).get("community").toString());
        round.fish(ALEX, "Alex", 0, 0, 0, 0, 0, true);
        round.fish(ALEX, "Alex", 1, 0, 0, 0, 0, true);
        controller.reload(config(0, REWARDS));
        assertEquals("{\"points\":30,\"goal\":20}", snapshot(STEVE).get("community").toString());

        controller.stop();
        assertFalse(snapshot(STEVE).has("community"));
        start(EventType.FISHING_DERBY);
        assertFalse(snapshot(STEVE).has("community"));
    }

    @Test
    void scorersAreOnlyThePlayersWithPoints() {
        Round quiz = start(EventType.WORD_SCRAMBLE);
        quiz.answer(STEVE, "Steve", "no idea");
        assertEquals(0, snapshot(STEVE).get("scorers").getAsInt());
        quiz.answer(ALEX, "Alex", quiz.solution());
        assertEquals(1, snapshot(STEVE).get("scorers").getAsInt());
        controller.stop();
        assertFalse(snapshot(STEVE).has("scorers"));

        Round fishing = start(EventType.FISHING_DERBY);
        for (int player = 1; player <= 7; player++) {
            fishing.fish(new UUID(0, player), "Player" + player, 0, 0, 0, 0, 0, false);
        }
        JsonObject json = snapshot(ALEX);
        assertEquals(7, json.get("scorers").getAsInt());
        assertEquals(5, json.getAsJsonArray("top").size());
        assertFalse(json.toString().contains("Player6"));
        assertFalse(json.toString().contains(STEVE.toString()));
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
    void rewardPartsHoldOnlyWhatCanBePaid() {
        String clock = "\"items\":[{\"id\":\"minecraft:clock\",\"count\":1}]}";
        assertEquals("{\"coins\":150,\"xp\":100," + clock, parts(EVERY_MOD));
        assertEquals("{\"coins\":150," + clock, parts("simpleeconomy"::equals));
        assertEquals("{\"xp\":100," + clock, parts("betterleveling"::equals));
        assertEquals("{" + clock, parts(NO_MOD));

        Config.Reward missing = new Config.Reward(5, 0, Map.of("missing:item", 1));
        controller = controller(config(0, new Config.Table(missing, missing, missing, missing)), 7);
        assertEquals("{\"coins\":5,\"items\":[]}", parts(EVERY_MOD));
    }

    @Test
    void rewardPartsAgreeWithTheText() {
        List<Predicate<String>> servers = List.of(EVERY_MOD, NO_MOD, "simpleeconomy"::equals, "betterleveling"::equals);
        for (EventType type : List.of(EventType.TRIVIA, EventType.SCAVENGER_HUNT)) {
            for (Predicate<String> installed : servers) {
                List<JsonObject> rows = objects(EventsApi.snapshot(controller, ALEX, installed), "rewards");
                start(type);
                rows.addAll(objects(EventsApi.snapshot(controller, ALEX, installed), "rewards"));
                controller.stop();
                assertEquals(type.flash() ? 6 : 7, rows.size());
                for (JsonObject row : rows) {
                    assertEquals(text(row, "value"), EventText.amounts(reward(row.getAsJsonObject("parts"))));
                }
            }
        }
    }

    @Test
    void aLongRewardIsNeverSentByHalf() {
        controller = controller(config(0, new Config.Table(itemKinds(8), itemKinds(9), itemKinds(8, "missing:item"),
                Config.Reward.NONE)), 7);
        List<JsonObject> rows = objects(snapshot(ALEX), "rewards");

        assertEquals(itemKinds(8), reward(rows.get(0).getAsJsonObject("parts")));
        assertFalse(rows.get(1).has("parts"));
        assertEquals(9, text(rows.get(1), "value").split(", ").length);
        assertEquals(8, reward(rows.get(2).getAsJsonObject("parts")).items().size());
    }

    @Test
    void oneUnsendableIdDropsAllParts() {
        String longest = idOfLength(128);
        assertEquals("{\"coins\":5,\"items\":[{\"id\":\"" + longest + "\",\"count\":2}]}",
                EventsApi.parts(new Config.Reward(5, 0, Map.of(longest, 2))).toString());
        for (String id : List.of(idOfLength(129), "longmod:Not An Id")) {
            assertNull(EventsApi.parts(new Config.Reward(5, 10, Map.of("minecraft:clock", 1, id, 2))), id);
        }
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
