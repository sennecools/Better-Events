package com.betterevents;

import com.betterevents.Config.Reward;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigTest {

    @TempDir
    Path dir;

    private Config load(String json) throws IOException {
        Path file = dir.resolve("betterevents.json");
        Files.writeString(file, json);
        return Config.load(file);
    }

    private String rejection(String json) {
        return assertThrows(IOException.class, () -> load(json)).getMessage();
    }

    @Test
    void writesDefaultsOnFirstLoadAndReadsThemBack() throws IOException {
        Path file = dir.resolve("config/betterevents.json");
        Config config = Config.load(file);

        assertEquals(Config.defaults(), config);
        assertEquals("shared", config.profile());
        assertEquals(120, config.intervalMinutes());
        assertEquals(15, config.eventDurationMinutes());
        assertEquals(5, config.flashDurationMinutes());
        assertEquals(2, config.minPlayers());
        assertEquals(17.0, config.minTps());
        assertEquals("", config.discordWebhookUrl());
        assertEquals(Set.of("shared", "atm10", "allthemons"), config.rewards().keySet());
        String written = Files.readString(file);
        assertEquals(config, Config.load(file));
        assertEquals(written, Files.readString(file));
    }

    @Test
    void missingSettingsKeepTheirDefaultsAndTheFileIsNotRewritten() throws IOException {
        String json = "{\"profile\": \"allthemons\", \"minPlayers\": 4}";
        Config config = load(json);

        assertEquals(4, config.minPlayers());
        assertEquals(120, config.intervalMinutes());
        assertEquals(Config.defaults().rewards().get("allthemons"), config.activeRewards());
        assertEquals(json, Files.readString(dir.resolve("betterevents.json")));
    }

    @Test
    void aConfiguredTableReplacesTheDefaultTableOfThatProfileOnly() throws IOException {
        Config config = load("""
                {"profile": "atm10", "rewards": {"atm10": {"first": {"coins": 7, "items": {"minecraft:dirt": 65}}}}}""");

        assertEquals(new Reward(7, 0, Map.of("minecraft:dirt", 65)), config.activeRewards().first());
        assertEquals(Reward.NONE, config.activeRewards().second());
        assertEquals(Config.defaults().rewards().get("shared"), config.rewards().get("shared"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "profile|\"vanilla\"", "profile|3", "intervalMinutes|0", "intervalMinutes|1.5", "intervalMinutes|\"60\"",
            "eventDurationMinutes|121", "flashDurationMinutes|121", "minPlayers|0", "communityGoal|-1",
            "minTps|20.5", "minTps|NaN", "minPlayers|99999999999", "discordWebhookUrl|null",
            "discordWebhookUrl|\"https://example.com/api/webhooks/1/a\"", "intervalMinute|60"})
    void rejectsInvalidSettings(String key, String value) {
        String message = rejection("{\"" + key + "\": " + value + "}");
        assertTrue(message.contains("betterevents.json"), message);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"coins\": -1}", "{\"xp\": 0.5}", "{\"coin\": 1}", "{\"items\": []}", "{\"items\": {\"diamond\": 1}}",
            "{\"items\": {\"minecraft:Bad Id\": 1}}", "{\"items\": {\"minecraft:diamond\": 0}}"})
    void rejectsInvalidRewardsAndNamesTheTier(String reward) {
        String message = rejection("{\"rewards\": {\"shared\": {\"third\": " + reward + "}}}");
        assertTrue(message.contains("rewards.shared.third"), message);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "[]", "{", "{\"rewards\": {\"other\": {}}}"})
    void rejectsMalformedFiles(String json) {
        rejection(json);
    }

    @Test
    void webhookErrorDoesNotLeakTheUrl() {
        assertTrue(!rejection("{\"discordWebhookUrl\": \"https://discord.com/secret\"}").contains("secret"));
    }

    @Test
    void acceptsADiscordWebhook() throws IOException {
        String url = "https://discord.com/api/webhooks/123/abc-DEF_4";
        assertEquals(url, load("{\"discordWebhookUrl\": \" " + url + " \"}").discordWebhookUrl());
    }
}
