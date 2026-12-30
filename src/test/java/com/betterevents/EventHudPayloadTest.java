package com.betterevents;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class EventHudPayloadTest {
    private static final Set<String> KEYS = Set.of("phase", "id", "kind", "title", "icon", "task", "prize",
            "durationMs", "remainingMs", "bar", "popup", "fireworks", "score", "place", "prompt", "progress", "goal",
            "targets", "standings", "result");
    private static final UUID ALEX = new UUID(0, 1);
    private static final UUID SAM = new UUID(0, 2);

    private static Round round(EventType type) {
        return new Round(type, "allthemons", 1_000, 101_000, new Random(1));
    }

    private static String raw(Round round, Config config, UUID viewer, String phase) {
        return EventHudPayload.json(round, config, viewer, 41_000, phase, true, false, true, mod -> true);
    }

    private static JsonObject data(Round round, UUID viewer, String phase) {
        return JsonParser.parseString(raw(round, Config.defaults(), viewer, phase)).getAsJsonObject();
    }

    private static boolean isItem(String id) {
        return BuiltInRegistries.ITEM.containsKey(ResourceLocation.parse(id));
    }

    @ParameterizedTest
    @EnumSource(EventType.class)
    void everyTypeSendsTheWholeContract(EventType type) {
        Round round = round(type);
        JsonObject data = data(round, ALEX, "start");

        assertEquals(KEYS, data.keySet());
        assertEquals("start", data.get("phase").getAsString());
        assertEquals(type.id() + ":1000", data.get("id").getAsString());
        assertTrue(Set.of("ranking", "finish", "trivia", "scramble").contains(data.get("kind").getAsString()));
        assertTrue(isItem(data.get("icon").getAsString()));
        assertEquals(data.get("icon").getAsString(), EventHudPayload.icon(type));
        assertFalse(data.get("title").getAsString().isEmpty());
        assertFalse(data.get("task").getAsString().isEmpty());
        assertEquals(100_000, data.get("durationMs").getAsLong());
        assertEquals(60_000, data.get("remainingMs").getAsLong());
        assertTrue(data.get("bar").getAsBoolean());
        assertFalse(data.get("popup").getAsBoolean());
        assertTrue(data.get("fireworks").getAsBoolean());
        assertEquals(0, data.get("place").getAsInt());
        assertEquals("", data.get("result").getAsString());
        int goal = type.mode() == EventType.Mode.RANKING ? 0 : round.goal();
        assertEquals(goal, data.get("goal").getAsInt());
        assertEquals(type.mode() == EventType.Mode.FINISH ? goal : 0, data.getAsJsonArray("targets").size());
    }

    @Test
    void clearNeedsNoRound() {
        assertEquals("{\"phase\":\"clear\"}",
                EventHudPayload.json(null, null, ALEX, 0, "clear", true, true, true, mod -> true));
    }

    @Test
    void prizesAreTheConfiguredOnesThatCanBePaid() {
        Round fishing = round(EventType.FISHING_DERBY);
        assertEquals(EventText.reward(Config.defaults().activeRewards().first(), mod -> true),
                data(fishing, ALEX, "start").get("prize").getAsString());
        assertEquals(EventText.reward(Config.defaults().activeRewards().quiz(), mod -> true),
                data(round(EventType.TRIVIA), ALEX, "start").get("prize").getAsString());

        String unpaid = EventHudPayload.json(fishing, Config.defaults(), ALEX, 0, "start", true, true, true, mod -> false);
        assertFalse(JsonParser.parseString(unpaid).getAsJsonObject().get("prize").getAsString().contains("coin"));
    }

    @Test
    void rankingIsPersonalAndListsTheTopThreeWithTheirPrizes() {
        Round round = round(EventType.APRICORN_HARVEST);
        List<UUID> players = List.of(ALEX, SAM, new UUID(0, 3), new UUID(0, 4));
        for (int player = 0; player < players.size(); player++) {
            for (int pick = 0; pick < players.size() - player; pick++) {
                round.harvest(players.get(player), "P" + player);
            }
        }

        JsonObject data = data(round, SAM, "finish");

        assertEquals(3, data.get("score").getAsInt());
        assertEquals(2, data.get("place").getAsInt());
        assertEquals(0, data.get("remainingMs").getAsLong());
        assertEquals("", data.get("result").getAsString());
        assertEquals(3, data.getAsJsonArray("standings").size());
        for (int place = 1; place <= 3; place++) {
            JsonObject row = data.getAsJsonArray("standings").get(place - 1).getAsJsonObject();
            assertEquals(players.get(place - 1).toString(), row.get("uuid").getAsString());
            assertEquals("P" + (place - 1), row.get("name").getAsString());
            assertEquals(5 - place, row.get("score").getAsInt());
            assertEquals(EventText.reward(Config.defaults().activeRewards().place(place), mod -> true),
                    row.get("prize").getAsString());
        }
    }

    @Test
    void emptyRankingEndsWithAFallback() {
        JsonObject data = data(round(EventType.BATTLE_BLITZ), ALEX, "finish");

        assertTrue(data.getAsJsonArray("standings").isEmpty());
        assertEquals("Nobody scored this time.", data.get("result").getAsString());
    }

    @Test
    void finishListTicksAndResultBelongToTheViewer() {
        Round round = round(EventType.SCAVENGER_HUNT);
        round.submit(ALEX, "Alex", round.targets().getFirst());
        round.targets().forEach(target -> round.submit(SAM, "Sam", target));

        JsonObject alex = data(round, ALEX, "finish");
        JsonObject sam = data(round, SAM, "finish");

        assertEquals(1, alex.get("progress").getAsInt());
        JsonObject first = alex.getAsJsonArray("targets").get(0).getAsJsonObject();
        assertEquals(round.targets().getFirst(), first.get("item").getAsString());
        assertEquals(Presentation.targetName(round.targets().getFirst()), first.get("name").getAsString());
        assertTrue(first.get("done").getAsBoolean());
        assertFalse(alex.getAsJsonArray("targets").get(1).getAsJsonObject().get("done").getAsBoolean());
        assertTrue(alex.get("result").getAsString()
                .startsWith("You got 1 of " + round.goal() + ". Your reward: "));
        assertTrue(sam.get("result").getAsString().startsWith("You finished the list! Your reward: "));
        assertEquals("1 player reached the goal.", data(round, new UUID(0, 9), "finish").get("result").getAsString());
    }

    @Test
    void mobAndPotionTargetsUseRegisteredItems() {
        Round mobs = round(EventType.VARIETY_MOB_BOUNTY);
        for (JsonElement target : data(mobs, ALEX, "start").getAsJsonArray("targets")) {
            String item = target.getAsJsonObject().get("item").getAsString();
            assertTrue(item.endsWith("_spawn_egg") && isItem(item), item);
        }

        List<String> crafts = data(round(EventType.PRECISION_CRAFT), ALEX, "start").getAsJsonArray("targets").asList()
                .stream().map(target -> target.getAsJsonObject().get("item").getAsString()).toList();
        assertTrue(crafts.contains("minecraft:potion"));
        assertTrue(crafts.stream().allMatch(item -> item.isEmpty() || isItem(item)));
    }

    @Test
    void quizzesNeverSendTheAnswer() {
        for (EventType type : List.of(EventType.TRIVIA, EventType.WORD_SCRAMBLE)) {
            for (String profile : List.of("shared", "atm10", "allthemons")) {
                for (int seed = 0; seed < 100; seed++) {
                    Round round = new Round(type, profile, 1_000, 101_000, new Random(seed));
                    Pattern answer = Pattern.compile("(?i)\\b" + Pattern.quote(round.solution()) + "\\b");
                    assertNoAnswer(round, answer);
                    round.answer(SAM, "Sam", round.solution());
                    assertNoAnswer(round, answer);
                }
            }
        }
    }

    private static void assertNoAnswer(Round round, Pattern answer) {
        for (String phase : List.of("start", "update", "finish")) {
            for (UUID viewer : List.of(ALEX, SAM)) {
                JsonObject data = data(round, viewer, phase);
                // A trivia question may name the possible answers itself.
                String prompt = data.remove("prompt").getAsString();
                // Scores and timers can equal a numeric answer.
                data.entrySet().removeIf(field -> field.getValue().isJsonPrimitive()
                        && field.getValue().getAsJsonPrimitive().isNumber());
                assertFalse(answer.matcher(data.toString()).find(), data.toString());
                if (round.type() == EventType.TRIVIA) {
                    assertEquals(round.prompt(), prompt);
                } else {
                    assertEquals("Unscramble " + prompt, round.prompt());
                    assertFalse(prompt.equalsIgnoreCase(round.solution()));
                }
            }
        }
    }

    @Test
    void oversizedTextIsCut() {
        Map<String, Integer> items = new LinkedHashMap<>();
        BuiltInRegistries.ITEM.keySet().stream().limit(200).forEach(id -> items.put(id.toString(), 64));
        Config.Reward huge = new Config.Reward(1, 1, items);
        Config defaults = Config.defaults();
        Config config = new Config(defaults.profile(), defaults.intervalMinutes(), defaults.eventDurationMinutes(),
                defaults.quizDurationSeconds(), defaults.minPlayers(), defaults.communityGoal(), defaults.minTps(), "",
                Map.of(defaults.profile(), new Config.Table(huge, huge, huge, huge, huge, huge, huge)));
        Round round = round(EventType.APRICORN_HARVEST);
        round.harvest(ALEX, "a".repeat(10_000));

        String json = raw(round, config, ALEX, "finish");

        assertTrue(json.length() <= 32_768);
        JsonObject data = JsonParser.parseString(json).getAsJsonObject();
        assertEquals(256, data.get("prize").getAsString().length());
        JsonObject row = data.getAsJsonArray("standings").get(0).getAsJsonObject();
        assertEquals(256, row.get("prize").getAsString().length());
        assertEquals(64, row.get("name").getAsString().length());
    }
}
