package com.betterevents;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class DiscordTest {
    private static final String PROFILE = "allthemons";
    private static Round round() {
        return new Round(EventType.APRICORN_HARVEST, PROFILE, 60_000, 120_000, new Random(1));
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
        JsonObject embed = embed(Discord.startPayload(round()));
        assertEquals("Apricorn Harvest started", embed.get("title").getAsString());
        assertEquals("<t:120:R>", field(embed, 0));
        assertEquals("1970-01-01T00:01:00Z", embed.get("timestamp").getAsString());
    }

    @Test
    void neitherPayloadHoldsTheWord() {
        for (int seed = 0; seed < 50; seed++) {
            Round round = new Round(EventType.WORD_SCRAMBLE, PROFILE, 60_000, 120_000, new Random(seed));
            String start = Discord.startPayload(round).toString();
            assertEquals(Round.Verdict.RIGHT, round.answer(new UUID(0, 1), "Alex", round.solution()));
            String payloads = start + Discord.podiumPayload(round, 50, Instant.EPOCH);
            assertFalse(payloads.toLowerCase(Locale.ROOT).contains(round.solution().toLowerCase(Locale.ROOT)), payloads);
        }
    }

    @Test
    void quizStartDoesNotAskForAnswersInDiscord() {
        for (EventType type : new EventType[] {EventType.WORD_SCRAMBLE, EventType.TRIVIA}) {
            Round round = new Round(type, PROFILE, 60_000, 120_000, new Random(1));
            String description = embed(Discord.startPayload(round)).get("description").getAsString();
            assertFalse(description.contains(EventText.how(type)));
            assertTrue(description.endsWith(
                "\nJoin the server to take part. Everyone who gets it right wins the same reward."));
        }
    }

    @Test
    void podiumEmbedEscapesNamesAndShowsTheCommunityGoal() {
        Round round = round();
        int points = round.harvest(new UUID(0, 1), "_Alex_");
        JsonObject embed = embed(Discord.podiumPayload(round, 50, Instant.EPOCH));
        assertEquals("**#1** \\_Alex\\_ - " + Presentation.points(points), embed.get("description").getAsString());
        assertEquals("1", field(embed, 0));
        assertEquals(round.total() + " / 50", field(embed, 1));
    }

    @Test
    void emptyPodiumStillHasADescription() {
        JsonObject embed = embed(Discord.podiumPayload(round(), 0, Instant.EPOCH));
        assertEquals("Nobody scored this time.", embed.get("description").getAsString());
        assertEquals("0", field(embed, 1));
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
        JsonObject payload = Discord.startPayload(round());
        try {
            assertDoesNotThrow(() -> Discord.post(uri, payload).get(15, TimeUnit.SECONDS));
            assertEquals(payload, JsonParser.parseString(body.get()));
        } finally {
            http.stop(0);
        }
        assertDoesNotThrow(() -> Discord.post(uri, payload).get(15, TimeUnit.SECONDS));
    }
}
