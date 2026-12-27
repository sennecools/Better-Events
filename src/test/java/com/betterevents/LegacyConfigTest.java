package com.betterevents;

import com.betterevents.Config.Reward;
import com.betterevents.Config.Table;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LegacyConfigTest {
    private static final FileTime LONG_AGO = FileTime.fromMillis(1_700_000_000_000L);
    private static final Map<String, Table> LIVE_REWARDS = Map.of(
            "shared", converted("minecraft:diamond", "minecraft:golden_carrot", "minecraft:experience_bottle", 8),
            "atm10", converted("allthemodium:allthemodium_nugget", "minecraft:golden_carrot", "minecraft:diamond", 2),
            "allthemons", converted("cobblemon:rare_candy", "cobblemon:poke_ball", "cobblemon:great_ball", 5));

    @TempDir
    Path dir;
    private Path oldFile;
    private Path newFile;

    @BeforeEach
    void files() {
        oldFile = dir.resolve("betterevents.json");
        newFile = dir.resolve("betterevents-settings.json");
    }

    private Config load(String json) throws IOException {
        Files.writeString(oldFile, json);
        return Config.load(dir);
    }

    private static Table converted(String prize, String participation, String community, int count) {
        Reward first = new Reward(500, 250, Map.of(prize, 5));
        Reward second = new Reward(300, 150, Map.of(prize, 3));
        Reward third = new Reward(150, 100, Map.of(prize, 1));
        return new Table(third, second, new Reward(25, 25, Map.of(participation, 2)),
                new Reward(100, 50, Map.of(community, count)), first, second, third);
    }

    private static String tier(String name, int coins, int xp, String item, int count) {
        return "\"%s\": {\"coins\": %d, \"xp\": %d, \"items\": {\"%s\": %d}}".formatted(name, coins, xp, item, count);
    }

    private static String table(String profile, String main, String participation, String community, int count) {
        return "\"%s\": {%s}".formatted(profile, String.join(", ",
                tier("first", 500, 250, main, 5), tier("second", 300, 150, main, 3), tier("third", 150, 100, main, 1),
                tier("participation", 50, 50, participation, 8), tier("communityGoal", 100, 50, community, count)));
    }

    private static String live(String profile) {
        return """
                {
                  "profile": "%s",
                  "intervalMinutes": 120,
                  "eventDurationMinutes": 15,
                  "flashDurationMinutes": 5,
                  "minPlayers": 2,
                  "communityGoal": 100,
                  "minTps": 17.0,
                  "discordWebhookUrl": "",
                  "rewards": {%s}
                }
                """.formatted(profile, String.join(", ",
                table("shared", "minecraft:diamond", "minecraft:golden_carrot", "minecraft:experience_bottle", 8),
                table("atm10", "allthemodium:allthemodium_nugget", "minecraft:golden_carrot", "minecraft:diamond", 2),
                table("allthemons", "cobblemon:rare_candy", "cobblemon:poke_ball", "cobblemon:great_ball", 5)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"atm10", "allthemons"})
    void convertsTheLiveSettingsAndLeavesTheOldFileAlone(String profile) throws IOException {
        Files.writeString(oldFile, live(profile));
        Files.setLastModifiedTime(oldFile, LONG_AGO);
        byte[] before = Files.readAllBytes(oldFile);

        Config config = Config.load(dir);

        assertEquals(new Config(profile, 120, 10, 90, 2, 100, 17.0, "", LIVE_REWARDS), config);
        assertEquals(LIVE_REWARDS.get(profile), config.activeRewards());
        String written = Files.readString(newFile);
        assertEquals(config, Config.load(dir));
        assertEquals(written, Files.readString(newFile));
        assertArrayEquals(before, Files.readAllBytes(oldFile));
        assertEquals(LONG_AGO, Files.getLastModifiedTime(oldFile));
        try (Stream<Path> files = Files.list(dir)) {
            assertEquals(List.of(newFile, oldFile), files.sorted().toList());
        }
    }

    @Test
    void keepsEverySettingTheOwnerChanged() throws IOException {
        String webhook = "https://discord.com/api/webhooks/123/abc-DEF_4";
        Config config = load("""
                {"profile": "atm10", "intervalMinutes": 45, "eventDurationMinutes": 20, "flashDurationMinutes": 3,
                 "minPlayers": 4, "communityGoal": 0, "minTps": 12.5, "discordWebhookUrl": " %s ",
                 "rewards": {"atm10": {"first": {"coins": 9}, "second": {"coins": 8, "items": {"minecraft:dirt": 65}},
                                       "third": {"xp": 7}, "communityGoal": {"coins": 5}}}}""".formatted(webhook));

        Reward second = new Reward(8, 0, Map.of("minecraft:dirt", 65));
        Reward third = new Reward(0, 7, Map.of());
        Table rewards = new Table(third, second, Reward.NONE, new Reward(5, 0, Map.of()),
                new Reward(9, 0, Map.of()), second, third);
        assertEquals(new Config("atm10", 45, 20, 180, 4, 0, 12.5, webhook,
                Map.of("shared", LIVE_REWARDS.get("shared"), "atm10", rewards,
                        "allthemons", LIVE_REWARDS.get("allthemons"))), config);
        assertEquals(config, Config.load(dir));
    }

    @ParameterizedTest
    @CsvSource({"50,minecraft:golden_carrot,8,25,2", "51,minecraft:golden_carrot,8,51,8",
            "50,minecraft:golden_carrot,9,50,9", "50,minecraft:dirt,8,50,8"})
    void onlyTheOldDefaultForTakingPartBecomesTheNewOne(int coins, String item, int count, int newCoins, int newCount)
            throws IOException {
        String participation = tier("participation", coins, 50, item, count);
        Config config = load("{\"rewards\": {\"shared\": {" + participation + "}}}");

        int xp = newCoins == 25 ? 25 : 50;
        assertEquals(new Reward(newCoins, xp, Map.of(item, newCount)), config.activeRewards().participation());
        assertEquals(Reward.NONE, config.activeRewards().first());
        assertEquals(config, Config.load(dir));
        assertFalse(Files.exists(dir.resolve(Config.BACKUP)));
    }

    @Test
    void settingsLeftOutOfTheOldFileGetTheNewDefaults() throws IOException {
        assertEquals(Config.defaults(), load("{}"));
    }

    @ParameterizedTest
    @CsvSource({"120,15,5,10,90", "15,15,5,10,90", "120,14,4,14,240", "120,16,6,16,360", "120,10,1,10,60",
            "10080,10080,10080,10080,604800"})
    void movesOnlyTheOldDefaultDurations(int interval, int event, int flash, int minutes, int seconds) throws IOException {
        Config config = load("{\"intervalMinutes\": %d, \"eventDurationMinutes\": %d, \"flashDurationMinutes\": %d}"
                .formatted(interval, event, flash));

        assertEquals(interval, config.intervalMinutes());
        assertEquals(minutes, config.eventDurationMinutes());
        assertEquals(seconds, config.quizDurationSeconds());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", "[]", "{", "{\"profile\": \"vanilla\"}", "{\"intervalMinutes\": 0}", "{\"intervalMinutes\": 10081}",
            "{\"intervalMinutes\": 14}", "{\"intervalMinutes\": 4, \"eventDurationMinutes\": 1}",
            "{\"eventDurationMinutes\": 121}", "{\"flashDurationMinutes\": 0}", "{\"flashDurationMinutes\": 1.5}",
            "{\"minPlayers\": 0}", "{\"communityGoal\": -1}", "{\"minTps\": 20.5}", "{\"discordWebhookUrl\": null}",
            "{\"quizDurationSeconds\": 90}", "{\"goals\": {}}", "{\"rewards\": {\"other\": {}}}",
            "{\"rewards\": {\"shared\": {\"quiz\": {}}}}", "{\"rewards\": {\"shared\": {\"first\": {\"coins\": -1}}}}",
            "{\"rewards\": {\"shared\": {\"third\": {\"items\": {\"diamond\": 1}}}}}"})
    void refusesWhatTheOldVersionRefusedAndWritesNothing(String json) throws IOException {
        String message = assertThrows(IOException.class, () -> load(json)).getMessage();

        assertTrue(message.contains(oldFile.toString()), message);
        assertEquals(json, Files.readString(oldFile));
        try (Stream<Path> files = Files.list(dir)) {
            assertEquals(List.of(oldFile), files.toList());
        }
    }

    @Test
    void theOldFileIsNotReadOnceTheSettingsFileExists() throws IOException {
        load("{\"minPlayers\": 3}");

        assertEquals(3, load("{\"minPlayers\": 9}").minPlayers());
        assertEquals(3, load("not valid").minPlayers());
        Files.delete(oldFile);
        assertEquals(3, Config.load(dir).minPlayers());
        assertFalse(Files.exists(oldFile));
    }

    @Test
    void replacesAHalfWrittenTemporaryFile() throws IOException {
        Path temporary = dir.resolve("betterevents-settings.json.tmp");
        Files.writeString(temporary, "{\"profile\"".repeat(2000));

        assertEquals("atm10", load(live("atm10")).profile());
        assertFalse(Files.exists(temporary));
    }

    @Test
    void webhookErrorDoesNotLeakTheUrl() {
        String message = assertThrows(IOException.class,
                () -> load("{\"discordWebhookUrl\": \"https://discord.com/secret\"}")).getMessage();
        assertFalse(message.contains("secret"), message);
    }
}
