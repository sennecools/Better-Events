package com.betterevents;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.mojang.logging.LogUtils;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

public record Config(
        String profile,
        int intervalMinutes,
        int eventDurationMinutes,
        int quizDurationSeconds,
        int minPlayers,
        int communityGoal,
        double minTps,
        String discordWebhookUrl,
        Map<String, Integer> goals,
        Map<String, Table> rewards) {

    static final String FILE = "betterevents-settings.json";
    static final int MAX_INTERVAL_MINUTES = 10_080;

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final int MIN_QUIZ_SECONDS = 10;
    private static final int MAX_GOAL = 1_000_000;
    private static final int MAX_ITEM_COUNT = 2_304;
    private static final long MAX_AMOUNT = 1_000_000_000L;
    private static final Pattern WEBHOOK = Pattern.compile(
            "https://(?:(?:ptb|canary)\\.)?discord(?:app)?\\.com/api/(?:v\\d+/)?webhooks/\\d+/[\\w-]+");

    public Config {
        range("intervalMinutes", intervalMinutes, 1, MAX_INTERVAL_MINUTES);
        range("eventDurationMinutes", eventDurationMinutes, 1, intervalMinutes);
        range("quizDurationSeconds", quizDurationSeconds, MIN_QUIZ_SECONDS, intervalMinutes * 60L);
        range("minPlayers", minPlayers, 1, Integer.MAX_VALUE);
        range("communityGoal", communityGoal, 0, Integer.MAX_VALUE);
        if (!(minTps >= 0 && minTps <= 20)) {
            throw invalid("minTps", "must be between 0 and 20");
        }
        if (!discordWebhookUrl.isEmpty() && !WEBHOOK.matcher(discordWebhookUrl).matches()) {
            throw invalid("discordWebhookUrl", "must be blank or a Discord webhook URL");
        }
        goals = Collections.unmodifiableMap(new LinkedHashMap<>(goals));
        known("goals", goals.keySet(), defaultGoals().keySet());
        goals.forEach((type, goal) -> range("goals." + type, goal, 1, MAX_GOAL));
        rewards = Collections.unmodifiableMap(new LinkedHashMap<>(rewards));
        if (!rewards.containsKey(profile)) {
            throw invalid("profile", "must be one of " + rewards.keySet());
        }
    }

    public record Reward(long coins, long xp, Map<String, Integer> items) {
        public static final Reward NONE = new Reward(0, 0, Map.of());

        public Reward {
            items = Collections.unmodifiableMap(new LinkedHashMap<>(items));
        }
    }

    public record Table(Reward quiz, Reward event, Reward participation, Reward communityGoal) {
        // Better-UI up to 3.4.0 reads the three places by reflection; NONE makes it skip those rows.
        public Reward first() {
            return Reward.NONE;
        }

        public Reward second() {
            return Reward.NONE;
        }

        public Reward third() {
            return Reward.NONE;
        }
    }

    public Table activeRewards() {
        return rewards.get(profile);
    }

    /** The full reward for everyone who reaches the goal of this event. */
    public Reward goalReward(EventType type) {
        return type.flash() ? activeRewards().quiz() : activeRewards().event();
    }

    public long durationMillis(EventType type) {
        return type.flash() ? quizDurationSeconds * 1_000L : eventDurationMinutes * 60_000L;
    }

    /** The points a player needs in a points event, and 1 for types without a configured goal. */
    public int pointsGoal(EventType type) {
        return goals.getOrDefault(type.id(), 1);
    }

    public static Config defaults() {
        Map<String, Table> rewards = new LinkedHashMap<>();
        rewards.put("shared", table(
                Map.of("minecraft:diamond", 1),
                Map.of("minecraft:diamond", 3),
                Map.of("minecraft:golden_carrot", 8),
                Map.of("minecraft:experience_bottle", 8)));
        rewards.put("atm10", table(
                Map.of("allthemodium:allthemodium_nugget", 1),
                Map.of("allthemodium:allthemodium_nugget", 3),
                Map.of("minecraft:golden_carrot", 8),
                Map.of("minecraft:diamond", 2)));
        rewards.put("allthemons", table(
                Map.of("cobblemon:rare_candy", 1),
                Map.of("cobblemon:rare_candy", 3),
                Map.of("cobblemon:poke_ball", 8),
                Map.of("cobblemon:great_ball", 5)));
        return new Config("shared", 120, 10, 90, 2, 100, 17.0, "", defaultGoals(), rewards);
    }

    private static Map<String, Integer> defaultGoals() {
        Map<String, Integer> goals = new LinkedHashMap<>();
        goals.put(EventType.FISHING_DERBY.id(), 50);
        goals.put(EventType.TYPE_CATCH_CONTEST.id(), 20);
        goals.put(EventType.BATTLE_BLITZ.id(), 25);
        goals.put(EventType.APRICORN_HARVEST.id(), 20);
        return goals;
    }

    private static Table table(Map<String, Integer> quiz, Map<String, Integer> event,
                               Map<String, Integer> participation, Map<String, Integer> communityGoal) {
        return new Table(new Reward(150, 100, quiz), new Reward(300, 150, event),
                new Reward(50, 50, participation), new Reward(100, 50, communityGoal));
    }

    /** Reads the settings file; a missing one is first made from the 1.0.0 file, or else from the defaults. */
    public static Config load(Path directory) throws IOException {
        Path file = directory.resolve(FILE);
        if (Files.notExists(file)) {
            Path legacy = directory.resolve(LegacyConfig.FILE);
            if (Files.notExists(legacy)) {
                write(file, defaults());
            } else {
                write(file, parse(legacy, LegacyConfig::convert));
                LOGGER.info("Converted {} to {}; the old file stays as it is and is no longer read", legacy, file);
            }
        }
        return parse(file, Config::read);
    }

    private static Config parse(Path file, Function<JsonElement, Config> reader) throws IOException {
        try {
            return reader.apply(JsonParser.parseString(Files.readString(file)));
        } catch (IllegalArgumentException | JsonParseException e) {
            throw new IOException("Invalid config " + file + ": " + e.getMessage(), e);
        }
    }

    private static void write(Path file, Config config) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        Path temporary = file.resolveSibling(FILE + ".tmp");
        try {
            Files.writeString(temporary, GSON.toJson(config) + "\n", StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE, StandardOpenOption.SYNC);
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static Config read(JsonElement file) {
        JsonObject root = overlay("config", GSON.toJsonTree(defaults()).getAsJsonObject(), file);
        JsonObject points = overlay("goals", GSON.toJsonTree(defaults().goals()).getAsJsonObject(), root.get("goals"));
        Map<String, Integer> goals = new LinkedHashMap<>();
        points.keySet().forEach(type -> goals.put(type, integer(points, type)));
        JsonObject tables = overlay("rewards", GSON.toJsonTree(defaults().rewards()).getAsJsonObject(), root.get("rewards"));
        Map<String, Table> rewards = new LinkedHashMap<>();
        tables.asMap().forEach((profile, table) -> rewards.put(profile, table("rewards." + profile, table)));
        return new Config(string(root, "profile"), integer(root, "intervalMinutes"),
                integer(root, "eventDurationMinutes"), integer(root, "quizDurationSeconds"),
                integer(root, "minPlayers"), integer(root, "communityGoal"), number(root, "minTps").doubleValue(),
                string(root, "discordWebhookUrl").strip(), goals, rewards);
    }

    private static Table table(String path, JsonElement json) {
        JsonObject table = tiers(path, json, "quiz", "event", "participation", "communityGoal");
        return new Table(reward(path, table, "quiz"), reward(path, table, "event"),
                reward(path, table, "participation"), reward(path, table, "communityGoal"));
    }

    /** A reward table in which every tier that is left out pays nothing. */
    static JsonObject tiers(String path, JsonElement json, String... tiers) {
        JsonObject none = new JsonObject();
        for (String tier : tiers) {
            none.add(tier, GSON.toJsonTree(Reward.NONE));
        }
        return overlay(path, none, json);
    }

    static Reward reward(String path, JsonObject table, String tier) {
        String at = path + "." + tier;
        JsonObject reward = overlay(at, GSON.toJsonTree(Reward.NONE).getAsJsonObject(), table.get(tier));
        JsonObject items = object(at + ".items", reward.get("items"));
        Map<String, Integer> counts = new LinkedHashMap<>();
        try {
            items.keySet().forEach(id -> counts.put(itemId(id), (int) amount(items, id, 1, MAX_ITEM_COUNT)));
            return new Reward(amount(reward, "coins", 0, MAX_AMOUNT), amount(reward, "xp", 0, MAX_AMOUNT), counts);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(at + ": " + e.getMessage(), e);
        }
    }

    private static String itemId(String id) {
        if (id.indexOf(':') < 1 || ResourceLocation.tryParse(id) == null) {
            throw invalid(id, "must be a namespace:item id");
        }
        return id;
    }

    static long amount(JsonObject json, String key, long min, long max) {
        long value = whole(json, key);
        range(key, value, min, max);
        return value;
    }

    static JsonObject overlay(String path, JsonObject defaults, JsonElement json) {
        JsonObject given = object(path, json);
        known(path, given.keySet(), defaults.keySet());
        given.asMap().forEach(defaults::add);
        return defaults;
    }

    static void known(String path, Set<String> keys, Set<String> expected) {
        for (String key : keys) {
            if (!expected.contains(key)) {
                throw invalid(path + "." + key, "is not a known setting, expected one of " + expected);
            }
        }
    }

    static JsonObject object(String path, JsonElement json) {
        if (json instanceof JsonObject object) {
            return object;
        }
        throw invalid(path, "must be an object");
    }

    static String string(JsonObject json, String key) {
        if (json.get(key) instanceof JsonPrimitive value && value.isString()) {
            return value.getAsString();
        }
        throw invalid(key, "must be a string");
    }

    static BigDecimal number(JsonObject json, String key) {
        if (json.get(key) instanceof JsonPrimitive value && value.isNumber()) {
            return value.getAsBigDecimal();
        }
        throw invalid(key, "must be a number");
    }

    private static long whole(JsonObject json, String key) {
        try {
            return number(json, key).longValueExact();
        } catch (ArithmeticException e) {
            throw invalid(key, "must be a whole number in range");
        }
    }

    static int integer(JsonObject json, String key) {
        return (int) amount(json, key, Integer.MIN_VALUE, Integer.MAX_VALUE);
    }

    private static void range(String key, long value, long min, long max) {
        if (value < min || value > max) {
            throw invalid(key, "must be between " + min + " and " + max);
        }
    }

    private static IllegalArgumentException invalid(String key, String problem) {
        return new IllegalArgumentException(key + " " + problem);
    }
}
