package com.betterevents;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.betterevents.Config.Reward;
import com.betterevents.Config.Table;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.util.FormattedCharSequence;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class DiscordTest {
    private static final String PROFILE = "allthemons";
    private static final Predicate<String> ALL_MODS = mod -> true;
    private static final Table REWARDS = new Table(
        new Reward(1, 0, Map.of()),
        new Reward(2, 0, Map.of()),
        new Reward(3, 0, Map.of()),
        new Reward(4, 0, Map.of()),
        new Reward(1_500, 250, Map.of("minecraft:diamond", 5)),
        new Reward(300, 0, Map.of()),
        Reward.NONE);

    private static Round round() {
        return round(EventType.APRICORN_HARVEST);
    }

    private static Round round(EventType type) {
        return new Round(type, PROFILE, 60_000, 120_000, new Random(1));
    }

    private static Config config(int communityGoal) {
        return new Config(PROFILE, 120, 10, 90, 2, communityGoal, 17, "", Map.of(PROFILE, REWARDS));
    }

    private static void score(Round round, int player, String name) {
        UUID id = new UUID(0, player);
        switch (round.type()) {
            case TRIVIA, WORD_SCRAMBLE -> round.answer(id, name, round.solution());
            case SCAVENGER_HUNT -> round.submit(id, name, round.targets().getFirst());
            case PRECISION_CRAFT -> round.craft(id, name, round.targets().getFirst());
            case VARIETY_MOB_BOUNTY -> round.kill(id, name, round.targets().getFirst());
            case FISHING_DERBY -> round.fish(id, name, 0, 64, 0, 0, 0, false);
            case TYPE_CATCH_CONTEST -> round.capture(id, name, "eevee", Set.copyOf(round.targets()), 0, false);
            case BATTLE_BLITZ -> round.battle(id, name, 10, 10);
            case APRICORN_HARVEST -> round.harvest(id, name);
        }
    }

    private static JsonObject embed(JsonObject payload) {
        assertTrue(payload.getAsJsonObject("allowed_mentions").getAsJsonArray("parse").isEmpty());
        return payload.getAsJsonArray("embeds").get(0).getAsJsonObject();
    }

    private static String field(JsonObject embed, int index) {
        return embed.getAsJsonArray("fields").get(index).getAsJsonObject().get("value").getAsString();
    }

    @Test
    void startEmbedHasTheEndTime() {
        JsonObject embed = embed(Discord.startPayload(round(), config(100), ALL_MODS));
        String text = embed.get("description").getAsString();
        assertTrue(text.contains("Prizes for 1st and 2nd."));
        assertFalse(text.contains("3rd"));
        assertEquals("Apricorn Harvest started", embed.get("title").getAsString());
        assertEquals("<t:120:R>", field(embed, 0));
        assertEquals("1970-01-01T00:01:00Z", embed.get("timestamp").getAsString());
    }

    @Test
    void neitherPayloadHoldsTheWord() {
        for (int seed = 0; seed < 50; seed++) {
            Round round = new Round(EventType.WORD_SCRAMBLE, PROFILE, 60_000, 120_000, new Random(seed));
            String start = Discord.startPayload(round, config(100), ALL_MODS).toString();
            assertEquals(Round.Verdict.RIGHT, round.answer(new UUID(0, 1), "Alex", round.solution()));
            String payloads = start + Discord.podiumPayload(round, config(50), ALL_MODS, Instant.EPOCH);
            assertFalse(payloads.toLowerCase(Locale.ROOT).contains(round.solution().toLowerCase(Locale.ROOT)), payloads);
        }
    }

    @Test
    void quizStartDoesNotAskForAnswersInDiscord() {
        for (EventType type : new EventType[] {EventType.WORD_SCRAMBLE, EventType.TRIVIA}) {
            Round round = new Round(type, PROFILE, 60_000, 120_000, new Random(1));
            String description = embed(Discord.startPayload(round, config(100), ALL_MODS)).get("description").getAsString();
            assertFalse(description.contains(EventText.how(type)));
            assertTrue(description.endsWith(
                "\nJoin the server to take part. Everyone who gets it right wins the same reward."));
        }
    }

    @ParameterizedTest
    @EnumSource(EventType.class)
    void startTellsHowToWinAndNamesNoGoalInARanking(EventType type) {
        Round round = round(type);
        String description = embed(Discord.startPayload(round, config(100), ALL_MODS)).get("description").getAsString();
        assertTrue(description.endsWith("\nJoin the server to take part. " +
                Presentation.promise(round, config(100), ALL_MODS)), description);
        if (type.mode() == EventType.Mode.RANKING) {
            for (String wrong : List.of("goal", "reach", "until you have", "/50")) {
                assertFalse(description.toLowerCase(Locale.ROOT).contains(wrong), description);
            }
        }
    }

    @ParameterizedTest
    @EnumSource(EventType.class)
    void resultsShowPrizesInARankingAndTheCommunityGoalElsewhere(EventType type) {
        Round round = round(type);
        score(round, 1, "_Alex_");
        assertTrue(round.total() > 0);
        JsonObject embed = embed(Discord.podiumPayload(round, config(50), ALL_MODS, Instant.EPOCH));
        String line = "**#1** \\_Alex\\_ - " + Presentation.points(round.total());
        assertEquals("1", field(embed, 0));
        if (type.mode() == EventType.Mode.RANKING) {
            assertEquals(line + " - 1,500 coins, 250 XP, 5x Diamond", embed.get("description").getAsString());
            assertEquals(1, embed.getAsJsonArray("fields").size());
        } else {
            assertEquals(line, embed.get("description").getAsString());
            assertEquals(round.total() + " / 50", field(embed, 1));
        }
    }

    @Test
    void everyPodiumPlaceShowsItsOwnPrizeAndAnEmptyOneNothing() {
        Round round = round();
        for (int player = 1; player <= 4; player++) {
            for (int plant = player; plant <= 4; plant++) {
                score(round, player, "Player" + player);
            }
        }
        JsonObject all = embed(Discord.podiumPayload(round, config(50), ALL_MODS, Instant.EPOCH));
        assertEquals("**#1** Player1 - 4 points - 1,500 coins, 250 XP, 5x Diamond\n"
            + "**#2** Player2 - 3 points - 300 coins\n"
            + "**#3** Player3 - 2 points", all.get("description").getAsString());
        assertEquals("4", field(all, 0));
        JsonObject itemsOnly = embed(Discord.podiumPayload(round, config(50), mod -> false, Instant.EPOCH));
        assertEquals("**#1** Player1 - 4 points - 5x Diamond\n"
            + "**#2** Player2 - 3 points\n"
            + "**#3** Player3 - 2 points", itemsOnly.get("description").getAsString());
    }

    @Test
    void prizeTextIsEscaped() {
        Round round = round();
        score(round, 1, "Alex");
        Language original = Language.getInstance();
        Language.inject(new Language() {
            @Override
            public String getOrDefault(String key, String fallback) {
                return "*Big* [Gem]";
            }

            @Override
            public boolean has(String key) {
                return true;
            }

            @Override
            public boolean isDefaultRightToLeft() {
                return false;
            }

            @Override
            public FormattedCharSequence getVisualOrder(FormattedText text) {
                return original.getVisualOrder(text);
            }
        });
        try {
            JsonObject embed = embed(Discord.podiumPayload(round, config(0), mod -> false, Instant.EPOCH));
            assertEquals("**#1** Alex - 1 point - 5x \\*Big\\* \\[Gem\\]", embed.get("description").getAsString());
        } finally {
            Language.inject(original);
        }
    }

    @ParameterizedTest
    @EnumSource(EventType.class)
    void emptyPodiumStillHasADescription(EventType type) {
        JsonObject embed = embed(Discord.podiumPayload(round(type), config(0), ALL_MODS, Instant.EPOCH));
        assertEquals("Nobody scored this time.", embed.get("description").getAsString());
        assertEquals("0", field(embed, 0));
        if (type.mode() == EventType.Mode.RANKING) {
            assertEquals(1, embed.getAsJsonArray("fields").size());
        } else {
            assertEquals("0", field(embed, 1));
        }
    }

    @Test
    void postSendsJsonAndSurvivesFailures() throws Exception {
        AtomicReference<String> body = new AtomicReference<>();
        HttpServer http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.createContext("/", exchange -> {
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
        });
        http.start();
        URI uri = URI.create("http://127.0.0.1:" + http.getAddress().getPort() + "/");
        JsonObject payload = Discord.startPayload(round(), config(100), ALL_MODS);
        try {
            assertDoesNotThrow(() -> Discord.post(uri, payload).get(15, TimeUnit.SECONDS));
            assertEquals(payload, JsonParser.parseString(body.get()));
        } finally {
            http.stop(0);
        }
        assertDoesNotThrow(() -> Discord.post(uri, payload).get(15, TimeUnit.SECONDS));
    }
}
