package com.betterevents;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.logging.LogUtils;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import net.neoforged.fml.ModList;
import org.slf4j.Logger;

final class Discord {
    private static final int START_COLOR = 0x2ECC71;
    private static final int PODIUM_COLOR = 0xF1C40F;
    private static final int MAX_NAME = 64;
    private static final int MAX_PROMPT = 1000;
    private static final int MAX_PRIZE = 500;
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();

    private Discord() {
    }

    static void started(Round round, Config config) {
        send(config, startPayload(round, config, ModList.get()::isLoaded));
    }

    static void finished(Round round, Config config) {
        send(config, podiumPayload(round, config, ModList.get()::isLoaded, Instant.now()));
    }

    private static void send(Config config, JsonObject payload) {
        if (!config.discordWebhookUrl().isBlank()) {
            post(URI.create(config.discordWebhookUrl()), payload);
        }
    }

    static CompletableFuture<Void> post(URI uri, JsonObject payload) {
        HttpRequest request = HttpRequest.newBuilder(uri)
            .timeout(TIMEOUT)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(payload.toString()))
            .build();
        return CLIENT.sendAsync(request, HttpResponse.BodyHandlers.discarding()).handle((response, error) -> {
            if (error != null) {
                // Only the type: exception messages can carry the secret webhook URL.
                Throwable cause = error.getCause() == null ? error : error.getCause();
                LOGGER.warn("Event not posted to Discord: {}", cause.getClass().getSimpleName());
            } else if (response.statusCode() / 100 != 2) {
                LOGGER.warn("Event post rejected by Discord: HTTP {}", response.statusCode());
            }
            return null;
        });
    }

    static JsonObject startPayload(Round round, Config config, Predicate<String> installed) {
        JsonObject embed = embed(Presentation.displayName(round.type()) + " started", START_COLOR,
            Instant.ofEpochMilli(round.startMillis()));
        // Not instructions(): "type the word in chat" would invite answers in the Discord channel.
        String assignment = Presentation.assignment(round).lines()
            .map(line -> escape(line, MAX_PROMPT))
            .collect(Collectors.joining("\n"));
        embed.addProperty("description",
            assignment + "\nJoin the server to take part. " + Presentation.promise(round, config, installed));
        JsonArray fields = new JsonArray();
        fields.add(field("Ends", "<t:" + round.endMillis() / 1000 + ":R>"));
        embed.add("fields", fields);
        return payload(embed);
    }

    static JsonObject podiumPayload(Round round, Config config, Predicate<String> installed, Instant now) {
        boolean ranking = round.type().mode() == EventType.Mode.RANKING;
        JsonObject embed = embed(Presentation.displayName(round.type()) + " results", PODIUM_COLOR, now);
        List<Round.Entry> podium = Presentation.podium(round);
        embed.addProperty("description", podium.isEmpty() ? "Nobody scored this time." : podium.stream()
            .map(entry -> "**#" + round.rank(entry.id()) + "** " + escape(entry.name(), MAX_NAME)
                + " - " + Presentation.points(entry.points())
                + (ranking ? prize(EventText.reward(Rewards.earned(config, round, entry.id()), installed)) : ""))
            .collect(Collectors.joining("\n")));
        JsonArray fields = new JsonArray();
        fields.add(field("Participants", Integer.toString(round.standings().size())));
        if (!ranking) {
            int goal = config.communityGoal(round.type());
            fields.add(field("Community total", goal > 0
                ? round.total() + " / " + goal
                : Integer.toString(round.total())));
        }
        embed.add("fields", fields);
        return payload(embed);
    }

    private static String prize(String reward) {
        return reward.isEmpty() ? "" : " - " + escape(reward, MAX_PRIZE);
    }

    private static JsonObject embed(String title, int color, Instant timestamp) {
        JsonObject embed = new JsonObject();
        embed.addProperty("title", title);
        embed.addProperty("color", color);
        embed.addProperty("timestamp", timestamp.toString());
        return embed;
    }

    private static JsonObject field(String name, String value) {
        JsonObject field = new JsonObject();
        field.addProperty("name", name);
        field.addProperty("value", value);
        field.addProperty("inline", true);
        return field;
    }

    private static JsonObject payload(JsonObject embed) {
        JsonArray embeds = new JsonArray();
        embeds.add(embed);
        JsonObject mentions = new JsonObject();
        mentions.add("parse", new JsonArray());
        JsonObject payload = new JsonObject();
        payload.add("embeds", embeds);
        payload.add("allowed_mentions", mentions);
        return payload;
    }

    private static String escape(String value, int max) {
        String line = value.strip().replaceAll("[\\s\\p{Cntrl}]+", " ");
        if (line.length() > max) {
            line = line.substring(0, Character.isHighSurrogate(line.charAt(max - 1)) ? max - 1 : max);
        }
        return line.replaceAll("[\\\\*_~`|<>\\[\\]()#@:-]", "\\\\$0");
    }
}
