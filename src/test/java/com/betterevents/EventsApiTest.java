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
            new Config.Reward(25, 25, Map.of("minecraft:golden_carrot", 2)),
            new Config.Reward(100, 50, Map.of("minecraft:experience_bottle", 8)),
            new Config.Reward(500, 250, Map.of("minecraft:diamond", 5)),
            new Config.Reward(300, 150, Map.of("minecraft:diamond", 3)),
            new Config.Reward(150, 100, Map.of("minecraft:diamond", 1)));
    private static final String COMMUNITY = "Community goal (100 points)=100 coins, 50 XP, 8x Bottle o' Enchanting";
    private static final int[] CATCHES = {17, 12, 9, 6, 6, 3, 1};
    private static final UUID UNSCORED = new UUID(0, 99);

    private long now = START;
    private Controller controller = controller(config(100, REWARDS), 7);

    private static Config config(int communityGoal, Config.Table rewards) {
        return config("shared", communityGoal, rewards);
    }

    private static Config config(String profile, int communityGoal, Config.Table rewards) {
        return new Config(profile, 30, 10, 90, 2, communityGoal, 15, "", Map.of(profile, rewards));
    }

    private static Config.Table everyTier(Config.Reward reward) {
        return new Config.Table(reward, reward, reward, reward, reward, reward, reward);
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

    /** Player 1 gets the first number of catches, player 2 the second and so on; each catch is 5 points. */
    private Round derby(int... catches) {
        Round round = start(EventType.FISHING_DERBY);
        for (int player = 1; player <= catches.length; player++) {
            for (int cast = 0; cast < catches[player - 1]; cast++) {
                round.fish(new UUID(0, player), "Player" + player, cast, 0, 0, 0, 0, false);
            }
        }
        return round;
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

    /** Every reward row as "mode place", with "-" for a row without a place. */
    private static List<String> places(JsonObject json) {
        return objects(json, "rewards").stream()
                .map(row -> text(row, "mode") + " " + (row.has("place") ? text(row, "place") : "-")).toList();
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
        assertEquals("answer", text(json, "mode"));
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
        assertEquals(List.of("answer -", "answer -"), places(json));
        for (String absent : List.of("rank", "answer", "steps", "partReward", "ahead", "next", "lastTitle", "lastMode", "lastAnswer")) {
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
        assertEquals("finish", text(json, "mode"));
        assertFalse(json.has("ahead"));
        assertEquals(EventText.how(EventType.SCAVENGER_HUNT), text(json, "how"));
        assertTrue(json.get("canSubmit").getAsBoolean());
        assertFalse(json.get("canAnswer").getAsBoolean());
        assertEquals("300 coins, 150 XP, 3x Clock", text(json, "reward"));
        assertEquals("25 coins, 25 XP, 2x Golden Carrot", text(json, "partReward"));
        assertEquals(List.of("Finish the list=300 coins, 150 XP, 3x Clock", "Take part=25 coins, 25 XP, 2x Golden Carrot",
                COMMUNITY), rows(json, "rewards", "value"));
        assertEquals(List.of("finish -", "finish 0", "finish -"), places(json));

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
        Round round = start(EventType.SCAVENGER_HUNT);
        assertEquals("{\"points\":0,\"goal\":20}", snapshot(STEVE).get("community").toString());
        round.targets().subList(0, 3).forEach(target -> round.submit(ALEX, "Alex", target));
        controller.reload(config(0, REWARDS));
        assertEquals("{\"points\":30,\"goal\":20}", snapshot(STEVE).get("community").toString());

        controller.stop();
        assertFalse(snapshot(STEVE).has("community"));
        start(EventType.SCAVENGER_HUNT);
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

        derby(1, 1, 1, 1, 1, 1, 1);
        JsonObject json = snapshot(ALEX);
        assertEquals(7, json.get("scorers").getAsInt());
        assertEquals(5, json.getAsJsonArray("top").size());
        assertFalse(json.toString().contains("Player6"));
        assertFalse(json.toString().contains(STEVE.toString()));
    }

    @Test
    void aRankingEventHasPlacesInsteadOfAGoal() {
        derby(CATCHES);
        JsonObject json = snapshot(new UUID(0, 4));

        assertEquals(Set.of("id", "round", "title", "mode", "remaining", "duration", "task", "how", "objective", "score", "rank",
                "top", "scorers", "ahead", "canAnswer", "canSubmit", "partReward", "rewards", "types"), json.keySet());
        assertEquals("ranking", text(json, "mode"));
        assertEquals(30, json.get("score").getAsInt());
        assertEquals(4, json.get("rank").getAsInt());
        assertEquals(7, json.get("scorers").getAsInt());
        assertFalse(json.get("canAnswer").getAsBoolean());
        assertEquals("25 coins, 25 XP, 2x Golden Carrot", text(json, "partReward"));
        assertEquals(List.of("1st place=500 coins, 250 XP, 5x Diamond", "2nd place=300 coins, 150 XP, 3x Diamond",
                "3rd place=150 coins, 100 XP, 1x Diamond", "Take part=25 coins, 25 XP, 2x Golden Carrot"),
                rows(json, "rewards", "value"));
        assertEquals(List.of("ranking 1", "ranking 2", "ranking 3", "ranking 0"), places(json));
        for (JsonObject row : objects(json, "top")) {
            assertEquals(Set.of("name", "value"), row.keySet());
        }
    }

    @Test
    void everyTypeSendsAGoalOnlyWhenItHasOne() {
        for (EventType type : EventType.values()) {
            controller = controller(config(type.allowed("atm10") ? "atm10" : "allthemons", 100, REWARDS), 7);
            start(type);
            JsonObject json = snapshot(ALEX);
            boolean ranking = type.mode() == EventType.Mode.RANKING;

            assertEquals(type.mode().id(), text(json, "mode"));
            for (String key : List.of("goal", "goalUnit", "progress", "reached", "community", "reward")) {
                assertEquals(!ranking, json.has(key), type + " " + key);
            }
            assertEquals(ranking, json.has("ahead"), type::toString);
            assertEquals(type.mode() == EventType.Mode.FINISH, json.has("steps"), type::toString);
            assertEquals(type.mode() != EventType.Mode.ANSWER, json.has("partReward"), type::toString);
            if (ranking) {
                String shown = json.toString().toLowerCase(Locale.ROOT);
                for (String wrong : List.of("goal", "until you", "everyone who", "/50")) {
                    assertFalse(shown.contains(wrong), shown);
                }
            }
        }
    }

    @Test
    void aheadIsTheNextPlaceAndWhatItTakes() {
        derby(CATCHES);
        assertFalse(snapshot(ALEX).has("ahead"));
        assertEquals("{\"place\":1,\"points\":26}", snapshot(STEVE).get("ahead").toString());
        assertEquals("{\"place\":3,\"points\":16}", snapshot(new UUID(0, 4)).get("ahead").toString());
        assertEquals("{\"place\":4,\"points\":1}", snapshot(new UUID(0, 5)).get("ahead").toString());
        assertEquals("{\"place\":3,\"points\":46}", snapshot(UNSCORED).get("ahead").toString());
        assertFalse(snapshot(UNSCORED).has("rank"));
        controller.stop();

        for (int[] catches : new int[][]{{}, {3}, {3, 2}}) {
            derby(catches);
            assertEquals("{\"place\":" + (catches.length + 1) + ",\"points\":1}", snapshot(UNSCORED).get("ahead").toString());
            controller.stop();
        }
    }

    @Test
    void afterARankingEventAScorerSeesTheOwnResult() {
        derby(CATCHES);
        controller.stop();
        List<Config.Reward> earned = List.of(REWARDS.first(), REWARDS.second(), REWARDS.third(), REWARDS.participation(),
                REWARDS.participation(), REWARDS.participation(), REWARDS.participation());
        for (int player = 1; player <= CATCHES.length; player++) {
            JsonObject json = snapshot(new UUID(0, player));
            assertEquals(Set.of("next", "canSubmit", "rewards", "types", "lastTitle", "lastMode", "lastTop", "lastScorers",
                    "lastRank", "lastScore", "lastReward"), json.keySet());
            assertEquals(player, json.get("lastRank").getAsInt());
            assertEquals(5 * CATCHES[player - 1], json.get("lastScore").getAsInt());
            assertEquals(earned.get(player - 1), reward(json.getAsJsonObject("lastReward")));
        }

        JsonObject sixth = snapshot(new UUID(0, 6));
        assertEquals("ranking", text(sixth, "lastMode"));
        assertEquals(7, sixth.get("lastScorers").getAsInt());
        assertEquals(List.of("Player1=1", "Player2=2", "Player3=3", "Player4=4", "Player5=5"), rows(sixth, "lastTop", "place"));
        for (JsonObject row : objects(sixth, "lastTop")) {
            assertEquals(Set.of("name", "value", "place"), row.keySet());
        }
        assertEquals("{\"coins\":25,\"xp\":25,\"items\":[{\"id\":\"minecraft:golden_carrot\",\"count\":2}]}",
                sixth.get("lastReward").toString());
    }

    @Test
    void afterARankingEventAnUnscoredReaderSeesNoOwnResult() {
        derby(CATCHES);
        controller.stop();
        assertEquals(Set.of("next", "canSubmit", "rewards", "types", "lastTitle", "lastMode", "lastTop", "lastScorers"),
                snapshot(UNSCORED).keySet());

        derby();
        controller.stop();
        assertEquals(0, snapshot(UNSCORED).get("lastScorers").getAsInt());
        assertTrue(snapshot(UNSCORED).getAsJsonArray("lastTop").isEmpty());
    }

    @Test
    void otherEventsLeaveNoRankingResult() {
        for (EventType type : List.of(EventType.SCAVENGER_HUNT, EventType.TRIVIA)) {
            Round round = start(type);
            round.targets().forEach(target -> round.submit(ALEX, "Alex", target));
            round.answer(ALEX, "Alex", round.solution());
            controller.stop();
            JsonObject json = snapshot(ALEX);

            assertEquals(type.mode().id(), text(json, "lastMode"));
            assertEquals(List.of("Alex=1"), rows(json, "lastTop", "place"));
            for (String absent : List.of("lastScorers", "lastRank", "lastScore", "lastReward")) {
                assertFalse(json.has(absent), absent);
            }
        }
    }

    @Test
    void allWinnersOfAQuizAreCountedBeyondTheShownRows() {
        Round quiz = start(EventType.TRIVIA);
        for (int player = 1; player <= 7; player++) {
            quiz.answer(new UUID(0, player), "Player" + player, quiz.solution());
        }
        quiz.answer(UNSCORED, "Unscored", "no idea");
        controller.stop();
        JsonObject json = snapshot(UNSCORED);

        assertEquals(7, json.get("lastWinners").getAsInt());
        assertEquals(List.of("Player1=true", "Player2=true", "Player3=true", "Player4=true", "Player5=true"),
                rows(json, "lastTop", "won"));
    }

    @Test
    void onlyWhoFinishedTheListWonAndGotTheFullReward() {
        controller = controller(config(0, REWARDS), 7);
        Round hunt = start(EventType.SCAVENGER_HUNT);
        UUID third = new UUID(0, 3);
        hunt.submit(ALEX, "Alex", hunt.targets().getFirst());
        hunt.targets().forEach(target -> hunt.submit(STEVE, "Steve", target));
        hunt.targets().forEach(target -> hunt.submit(third, "Third", target));
        controller.stop();
        JsonObject json = snapshot(ALEX);

        assertEquals(2, json.get("lastWinners").getAsInt());
        assertEquals(List.of("Steve=true", "Third=true", "Alex=false"), rows(json, "lastTop", "won"));
        assertEquals(Map.of(STEVE, REWARDS.event(), third, REWARDS.event(), ALEX, REWARDS.participation()),
                Rewards.payouts(controller.lastConfig(), hunt));
    }

    @Test
    void anEventWithoutWinnersSaysZero() {
        for (EventType type : List.of(EventType.SCAVENGER_HUNT, EventType.TRIVIA)) {
            start(type);
            controller.stop();
            assertEquals(0, snapshot(ALEX).get("lastWinners").getAsInt());
            assertTrue(snapshot(ALEX).getAsJsonArray("lastTop").isEmpty());
        }

        Round hunt = start(EventType.SCAVENGER_HUNT);
        hunt.submit(ALEX, "Alex", hunt.targets().getFirst());
        controller.stop();
        assertEquals(0, snapshot(ALEX).get("lastWinners").getAsInt());
        assertEquals(List.of("Alex=false"), rows(snapshot(ALEX), "lastTop", "won"));
    }

    @Test
    void theLastRewardIsWhatWasPaidThen() {
        derby(CATCHES);
        controller.reload(config(0, everyTier(Config.Reward.NONE)));
        controller.stop();
        assertEquals(REWARDS.first(), reward(snapshot(ALEX).getAsJsonObject("lastReward")));

        controller.reload(config(0, everyTier(new Config.Reward(7, 0, Map.of()))));
        start(EventType.TRIVIA);
        assertEquals(REWARDS.first(), reward(snapshot(ALEX).getAsJsonObject("lastReward")));
        assertEquals("{\"items\":[{\"id\":\"minecraft:diamond\",\"count\":5}]}",
                EventsApi.snapshot(controller, ALEX, NO_MOD).get("lastReward").toString());
    }

    @Test
    void aLastRewardThatCannotBeSentIsLeftOut() {
        controller = controller(config(0, everyTier(itemKinds(9))), 7);
        derby(1);
        controller.stop();
        JsonObject json = snapshot(ALEX);

        assertEquals(1, json.get("lastRank").getAsInt());
        assertFalse(json.has("lastReward"));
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
        assertEquals(kinds.stream().map(type -> Presentation.displayName(type) + "=" + type.mode().id()).toList(),
                rows(json, "types", "mode"));
        assertEquals(List.of("Points events: 1st place=500 coins, 250 XP, 5x Diamond",
                "Points events: 2nd place=300 coins, 150 XP, 3x Diamond",
                "Points events: 3rd place=150 coins, 100 XP, 1x Diamond",
                "Points events: take part=25 coins, 25 XP, 2x Golden Carrot",
                "Lists: finish everything=300 coins, 150 XP, 3x Clock",
                "Lists: take part=25 coins, 25 XP, 2x Golden Carrot",
                "Lists: community goal (100 points)=100 coins, 50 XP, 8x Bottle o' Enchanting",
                "Quizzes: right answer=150 coins, 100 XP, 1x Clock",
                "Quizzes: community goal (100 points)=100 coins, 50 XP, 8x Bottle o' Enchanting"), rows(json, "rewards", "value"));
        assertEquals(List.of("ranking 1", "ranking 2", "ranking 3", "ranking 0", "finish -", "finish 0", "finish -",
                "answer -", "answer -"), places(json));
        for (String live : List.of("title", "id", "round", "task", "goal", "canAnswer", "reward", "lastTitle", "lastTop", "lastAnswer")) {
            assertFalse(json.has(live), live);
        }
    }

    @Test
    void onlyRewardsThatCanBePaidArePromised() {
        assertEquals(List.of("Points events: 1st place=5x Diamond", "Points events: 2nd place=3x Diamond",
                        "Points events: 3rd place=1x Diamond", "Points events: take part=2x Golden Carrot",
                        "Lists: finish everything=3x Clock", "Lists: take part=2x Golden Carrot",
                        "Lists: community goal (100 points)=8x Bottle o' Enchanting", "Quizzes: right answer=1x Clock",
                        "Quizzes: community goal (100 points)=8x Bottle o' Enchanting"),
                rows(EventsApi.snapshot(controller, ALEX, NO_MOD), "rewards", "value"));
        assertEquals("Points events: 1st place=250 XP, 5x Diamond",
                rows(EventsApi.snapshot(controller, ALEX, "betterleveling"::equals), "rewards", "value").getFirst());

        Config.Reward missing = new Config.Reward(0, 0, Map.of("missing:item", 1));
        controller = controller(config(100, new Config.Table(REWARDS.quiz(), missing, Config.Reward.NONE, missing,
                missing, REWARDS.second(), Config.Reward.NONE)), 7);
        assertEquals(List.of("Points events: 2nd place=300 coins, 150 XP, 3x Diamond",
                "Quizzes: right answer=150 coins, 100 XP, 1x Clock"), rows(snapshot(ALEX), "rewards", "value"));
        assertEquals(List.of("ranking 2", "answer -"), places(snapshot(ALEX)));
    }

    @Test
    void rewardPartsHoldOnlyWhatCanBePaid() {
        String diamonds = "\"items\":[{\"id\":\"minecraft:diamond\",\"count\":5}]}";
        assertEquals("{\"coins\":500,\"xp\":250," + diamonds, parts(EVERY_MOD));
        assertEquals("{\"coins\":500," + diamonds, parts("simpleeconomy"::equals));
        assertEquals("{\"xp\":250," + diamonds, parts("betterleveling"::equals));
        assertEquals("{" + diamonds, parts(NO_MOD));

        Config.Reward missing = new Config.Reward(5, 0, Map.of("missing:item", 1));
        controller = controller(config(0, everyTier(missing)), 7);
        assertEquals("{\"coins\":5,\"items\":[]}", parts(EVERY_MOD));
    }

    @Test
    void rewardPartsAgreeWithTheText() {
        List<Predicate<String>> servers = List.of(EVERY_MOD, NO_MOD, "simpleeconomy"::equals, "betterleveling"::equals);
        Map<EventType, Integer> running = Map.of(EventType.TRIVIA, 2, EventType.SCAVENGER_HUNT, 3, EventType.FISHING_DERBY, 4);
        for (EventType type : running.keySet()) {
            for (Predicate<String> installed : servers) {
                List<JsonObject> rows = objects(EventsApi.snapshot(controller, ALEX, installed), "rewards");
                start(type);
                rows.addAll(objects(EventsApi.snapshot(controller, ALEX, installed), "rewards"));
                controller.stop();
                assertEquals(9 + running.get(type), rows.size());
                for (JsonObject row : rows) {
                    assertEquals(text(row, "value"), EventText.amounts(reward(row.getAsJsonObject("parts"))));
                }
            }
        }
    }

    @Test
    void aLongRewardIsNeverSentByHalf() {
        controller = controller(config(0, new Config.Table(Config.Reward.NONE, Config.Reward.NONE, itemKinds(8, "missing:item"),
                Config.Reward.NONE, itemKinds(8), itemKinds(9), Config.Reward.NONE)), 7);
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
        controller.reload(config(0, everyTier(Config.Reward.NONE)));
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
        assertTrue(running.contains("For taking part only: 2x Golden Carrot"), running::toString);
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
