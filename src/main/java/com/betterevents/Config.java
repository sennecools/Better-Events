package com.betterevents;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import net.minecraft.resources.ResourceLocation;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

public record Config(
        String profile,
        int intervalMinutes,
        int eventDurationMinutes,
        int flashDurationMinutes,
        int minPlayers,
        int communityGoal,
        double minTps,
        String discordWebhookUrl,
        Map<String, Table> rewards) {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final int MAX_INTERVAL_MINUTES = 10_080;
    private static final int MAX_ITEM_COUNT = 2_304;
    private static final long MAX_AMOUNT = 1_000_000_000L;
    private static final Pattern WEBHOOK = Pattern.compile(
            "https://(?:(?:ptb|canary)\\.)?discord(?:app)?\\.com/api/(?:v\\d+/)?webhooks/\\d+/[\\w-]+");

    public Config {
        range("intervalMinutes", intervalMinutes, 1, MAX_INTERVAL_MINUTES);
        range("eventDurationMinutes", eventDurationMinutes, 1, intervalMinutes);
        range("flashDurationMinutes", flashDurationMinutes, 1, intervalMinutes);
        range("minPlayers", minPlayers, 1, Integer.MAX_VALUE);
        range("communityGoal", communityGoal, 0, Integer.MAX_VALUE);
        if (!(minTps >= 0 && minTps <= 20)) {
            throw invalid("minTps", "must be between 0 and 20");
        }
        if (!discordWebhookUrl.isEmpty() && !WEBHOOK.matcher(discordWebhookUrl).matches()) {
            throw invalid("discordWebhookUrl", "must be blank or a Discord webhook URL");
        }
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

    public record Table(Reward first, Reward second, Reward third, Reward participation, Reward communityGoal) {
    }

    public Table activeRewards() {
        return rewards.get(profile);
    }

    public static Config defaults() {
        Map<String, Table> rewards = new LinkedHashMap<>();
        rewards.put("shared", table(
                Map.of("minecraft:diamond", 5),
                Map.of("minecraft:diamond", 3),
                Map.of("minecraft:diamond", 1),
                Map.of("minecraft:golden_carrot", 8),
                Map.of("minecraft:experience_bottle", 8)));
        rewards.put("atm10", table(
                Map.of("allthemodium:allthemodium_nugget", 5),
                Map.of("allthemodium:allthemodium_nugget", 3),
                Map.of("allthemodium:allthemodium_nugget", 1),
                Map.of("minecraft:golden_carrot", 8),
                Map.of("minecraft:diamond", 2)));
        rewards.put("allthemons", table(
                Map.of("cobblemon:rare_candy", 5),
                Map.of("cobblemon:rare_candy", 3),
                Map.of("cobblemon:rare_candy", 1),
                Map.of("cobblemon:poke_ball", 8),
                Map.of("cobblemon:great_ball", 5)));
        return new Config("shared", 120, 15, 5, 2, 100, 17.0, "", rewards);
    }

    private static Table table(Map<String, Integer> first, Map<String, Integer> second, Map<String, Integer> third,
                               Map<String, Integer> participation, Map<String, Integer> communityGoal) {
        return new Table(new Reward(500, 250, first), new Reward(300, 150, second), new Reward(150, 100, third),
                new Reward(50, 50, participation), new Reward(100, 50, communityGoal));
    }

    /** Writes the defaults when the file is missing; an existing file is never rewritten. */
    public static Config load(Path file) throws IOException {
        if (Files.notExists(file)) {
            Files.createDirectories(file.toAbsolutePath().getParent());
            Files.writeString(file, GSON.toJson(defaults()) + "\n", StandardOpenOption.CREATE_NEW);
        }
        try {
            return read(JsonParser.parseString(Files.readString(file)));
        } catch (IllegalArgumentException | JsonParseException e) {
            throw new IOException("Invalid config " + file + ": " + e.getMessage(), e);
        }
    }

    private static Config read(JsonElement file) {
        JsonObject root = overlay("config", GSON.toJsonTree(defaults()).getAsJsonObject(), file);
        JsonObject tables = overlay("rewards", GSON.toJsonTree(defaults().rewards()).getAsJsonObject(), root.get("rewards"));
        Map<String, Table> rewards = new LinkedHashMap<>();
        tables.asMap().forEach((profile, table) -> rewards.put(profile, table("rewards." + profile, table)));
        return new Config(string(root, "profile"), integer(root, "intervalMinutes"),
                integer(root, "eventDurationMinutes"), integer(root, "flashDurationMinutes"),
                integer(root, "minPlayers"), integer(root, "communityGoal"), number(root, "minTps").doubleValue(),
                string(root, "discordWebhookUrl").strip(), rewards);
    }

    private static Table table(String path, JsonElement json) {
        JsonObject none = GSON.toJsonTree(new Table(Reward.NONE, Reward.NONE, Reward.NONE, Reward.NONE, Reward.NONE))
                .getAsJsonObject();
        JsonObject table = overlay(path, none, json);
        return new Table(reward(path, table, "first"), reward(path, table, "second"), reward(path, table, "third"),
                reward(path, table, "participation"), reward(path, table, "communityGoal"));
    }

    private static Reward reward(String path, JsonObject table, String tier) {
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

    private static long amount(JsonObject json, String key, long min, long max) {
        long value = whole(json, key);
        range(key, value, min, max);
        return value;
    }

    private static JsonObject overlay(String path, JsonObject defaults, JsonElement json) {
        object(path, json).asMap().forEach((key, value) -> {
            if (!defaults.has(key)) {
                throw invalid(path + "." + key, "is not a known setting, expected one of " + defaults.keySet());
            }
            defaults.add(key, value);
        });
        return defaults;
    }

    private static JsonObject object(String path, JsonElement json) {
        if (json instanceof JsonObject object) {
            return object;
        }
        throw invalid(path, "must be an object");
    }

    private static String string(JsonObject json, String key) {
        if (json.get(key) instanceof JsonPrimitive value && value.isString()) {
            return value.getAsString();
        }
        throw invalid(key, "must be a string");
    }

    private static BigDecimal number(JsonObject json, String key) {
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

    private static int integer(JsonObject json, String key) {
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
