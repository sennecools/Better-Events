package com.betterevents;

import com.betterevents.Config.Reward;
import com.betterevents.Config.Table;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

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
        JsonObject root = Config.overlay(Config.ROOT, JsonParser.parseString(DEFAULTS).getAsJsonObject(), file,
                Config::refuse);
        int interval = (int) Config.amount(Config.ROOT, root, "intervalMinutes", 1, Config.MAX_INTERVAL_MINUTES);
        int event = (int) Config.amount(Config.ROOT, root, "eventDurationMinutes", 1, interval);
        int flash = (int) Config.amount(Config.ROOT, root, "flashDurationMinutes", 1, interval);
        return new Config(Config.string(root, "profile"), interval,
                event == DEFAULT_EVENT_MINUTES ? defaults.eventDurationMinutes() : event,
                flash == DEFAULT_FLASH_MINUTES ? defaults.quizDurationSeconds() : flash * 60,
                Config.integer(root, "minPlayers"), Config.integer(root, "communityGoal"),
                Config.number(Config.ROOT, root, "minTps").doubleValue(),
                Config.string(root, "discordWebhookUrl").strip(),
                Config.tables(root.get("rewards"), Config::refuse, LegacyConfig::table));
    }

    /** The old third and second place also became the quiz and event reward in 1.1.0. */
    private static Table table(String profile, JsonElement json) {
        String path = "rewards." + profile;
        JsonObject table = Config.tiers(path, json, Config::refuse,
                "first", "second", "third", "participation", "communityGoal");
        Reward second = Config.reward(path, table, "second", Config::refuse);
        Reward third = Config.reward(path, table, "third", Config::refuse);
        Reward participation = Config.reward(path, table, "participation", Config::refuse);
        if (participation.equals(Config.OLD_PARTICIPATION.get(profile))) {
            participation = Config.defaults().rewards().get(profile).participation();
        }
        return new Table(third, second, participation, Config.reward(path, table, "communityGoal", Config::refuse),
                Config.reward(path, table, "first", Config::refuse), second, third);
    }
}
