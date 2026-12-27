package com.betterevents;

import com.betterevents.Config.Table;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.LinkedHashMap;
import java.util.Map;

/** Reads the 1.0.0 config as strictly as 1.0.0 did. That file is never changed, so the old jar can still start. */
final class LegacyConfig {
    static final String FILE = "betterevents.json";

    private static final int DEFAULT_EVENT_MINUTES = 15;
    private static final int DEFAULT_FLASH_MINUTES = 5;
    private static final String DEFAULTS = """
            {"profile": "shared", "intervalMinutes": 120, "eventDurationMinutes": %d, "flashDurationMinutes": %d,
             "minPlayers": 2, "communityGoal": 100, "minTps": 17.0, "discordWebhookUrl": "", "rewards": {}}"""
            .formatted(DEFAULT_EVENT_MINUTES, DEFAULT_FLASH_MINUTES);

    private LegacyConfig() {
    }

    static Config convert(JsonElement file) {
        Config defaults = Config.defaults();
        JsonObject root = Config.overlay("config", JsonParser.parseString(DEFAULTS).getAsJsonObject(), file);
        int interval = (int) Config.amount(root, "intervalMinutes", 1, Config.MAX_INTERVAL_MINUTES);
        int event = (int) Config.amount(root, "eventDurationMinutes", 1, interval);
        int flash = (int) Config.amount(root, "flashDurationMinutes", 1, interval);
        return new Config(Config.string(root, "profile"), interval,
                event == DEFAULT_EVENT_MINUTES ? defaults.eventDurationMinutes() : event,
                flash == DEFAULT_FLASH_MINUTES ? defaults.quizDurationSeconds() : flash * 60,
                Config.integer(root, "minPlayers"), Config.integer(root, "communityGoal"),
                Config.number(root, "minTps").doubleValue(), Config.string(root, "discordWebhookUrl").strip(),
                defaults.goals(), rewards(defaults.rewards(), root.get("rewards")));
    }

    private static Map<String, Table> rewards(Map<String, Table> defaults, JsonElement json) {
        JsonObject tables = Config.object("rewards", json);
        Config.known("rewards", tables.keySet(), defaults.keySet());
        Map<String, Table> rewards = new LinkedHashMap<>(defaults);
        tables.asMap().forEach((profile, table) -> rewards.put(profile, table("rewards." + profile, table)));
        return rewards;
    }

    private static Table table(String path, JsonElement json) {
        JsonObject table = Config.tiers(path, json, "first", "second", "third", "participation", "communityGoal");
        // The first place is no longer paid, but a mistake in it is still an error, as in 1.0.0.
        Config.reward(path, table, "first");
        return new Table(Config.reward(path, table, "third"), Config.reward(path, table, "second"),
                Config.reward(path, table, "participation"), Config.reward(path, table, "communityGoal"));
    }
}
