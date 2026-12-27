package com.betterevents;

import com.betterevents.Config.Reward;
import com.betterevents.Config.Table;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigTest {
    private static final String FILE = "betterevents-settings.json";

    @TempDir
    Path dir;

    private Config load(String json) throws IOException {
        Files.writeString(dir.resolve(FILE), json);
        return Config.load(dir);
    }

    private String rejection(String json) {
        return assertThrows(IOException.class, () -> load(json)).getMessage();
    }

    private static Config with(int quizSeconds, Map<String, Integer> goals) {
        return new Config("shared", 120, 10, quizSeconds, 2, 100, 17.0, "", goals, Config.defaults().rewards());
    }

    @Test
    void writesDefaultsOnFirstLoadAndReadsThemBack() throws IOException {
        Path folder = dir.resolve("new/config");
        Config config = Config.load(folder);

        assertEquals(Config.defaults(), config);
        assertEquals("shared", config.profile());
        assertEquals(120, config.intervalMinutes());
        assertEquals(10, config.eventDurationMinutes());
        assertEquals(90, config.quizDurationSeconds());
        assertEquals(2, config.minPlayers());
        assertEquals(100, config.communityGoal());
        assertEquals(17.0, config.minTps());
        assertEquals("", config.discordWebhookUrl());
        assertEquals(Map.of("fishing_derby", 50, "type_catch_contest", 20, "battle_blitz", 25, "apricorn_harvest", 20),
                config.goals());
        assertEquals(Set.of("shared", "atm10", "allthemons"), config.rewards().keySet());
        String written = Files.readString(folder.resolve(FILE));
        assertEquals(config, Config.load(folder));
        assertEquals(written, Files.readString(folder.resolve(FILE)));
        try (Stream<Path> files = Files.list(folder)) {
            assertEquals(List.of(folder.resolve(FILE)), files.toList());
        }
    }

    @ParameterizedTest
    @CsvSource({"shared,minecraft:diamond", "atm10,allthemodium:allthemodium_nugget", "allthemons,cobblemon:rare_candy"})
    void defaultRewardsAreTheOldThirdAndSecondPlace(String profile, String item) {
        Table table = Config.defaults().rewards().get(profile);

        assertEquals(new Reward(150, 100, Map.of(item, 1)), table.quiz());
        assertEquals(new Reward(300, 150, Map.of(item, 3)), table.event());
    }

    @Test
    void placesPayNothingForAnOlderBetterUi() throws ReflectiveOperationException {
        for (String place : List.of("first", "second", "third")) {
            assertEquals(Reward.NONE, Table.class.getDeclaredMethod(place).invoke(Config.defaults().activeRewards()));
        }
    }

    @Test
    void missingSettingsKeepTheirDefaultsAndTheFileIsNotRewritten() throws IOException {
        String json = "{\"profile\": \"allthemons\", \"minPlayers\": 4, \"goals\": {\"fishing_derby\": 70}}";
        Config config = load(json);

        assertEquals(4, config.minPlayers());
        assertEquals(120, config.intervalMinutes());
        assertEquals(90, config.quizDurationSeconds());
        assertEquals(70, config.pointsGoal(EventType.FISHING_DERBY));
        assertEquals(25, config.pointsGoal(EventType.BATTLE_BLITZ));
        assertEquals(Config.defaults().rewards().get("allthemons"), config.activeRewards());
        assertEquals(json, Files.readString(dir.resolve(FILE)));
    }

    @Test
    void aConfiguredTableReplacesTheDefaultTableOfThatProfileOnly() throws IOException {
        Config config = load("""
                {"profile": "atm10", "rewards": {"atm10": {"quiz": {"coins": 7, "items": {"minecraft:dirt": 65}}}}}""");

        assertEquals(new Reward(7, 0, Map.of("minecraft:dirt", 65)), config.activeRewards().quiz());
        assertEquals(Reward.NONE, config.activeRewards().event());
        assertEquals(Config.defaults().rewards().get("shared"), config.rewards().get("shared"));
    }

    @ParameterizedTest
    @EnumSource(EventType.class)
    void quizzesAndLongerEventsHaveTheirOwnLengthAndReward(EventType type) {
        Config config = Config.defaults();
        boolean quiz = type == EventType.TRIVIA || type == EventType.WORD_SCRAMBLE;

        assertEquals(quiz ? 90_000 : 600_000, config.durationMillis(type));
        assertEquals(quiz ? config.activeRewards().quiz() : config.activeRewards().event(), config.goalReward(type));
    }

    @ParameterizedTest
    @CsvSource({"FISHING_DERBY,50", "TYPE_CATCH_CONTEST,20", "BATTLE_BLITZ,25", "APRICORN_HARVEST,20", "TRIVIA,1",
            "WORD_SCRAMBLE,1", "SCAVENGER_HUNT,1", "PRECISION_CRAFT,1", "VARIETY_MOB_BOUNTY,1"})
    void onlyPointsEventsHaveAConfiguredGoal(EventType type, int goal) {
        assertEquals(goal, Config.defaults().pointsGoal(type));
    }

    @ParameterizedTest
    @CsvSource({"1,1,10", "1,1,60", "120,120,7200", "10080,10080,604800"})
    void acceptsTheLimitsOfTheDurations(int interval, int event, int quiz) throws IOException {
        Config config = load("{\"intervalMinutes\": %d, \"eventDurationMinutes\": %d, \"quizDurationSeconds\": %d}"
                .formatted(interval, event, quiz));

        assertEquals(event * 60_000L, config.durationMillis(EventType.FISHING_DERBY));
        assertEquals(quiz * 1_000L, config.durationMillis(EventType.TRIVIA));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 1_000_000})
    void acceptsTheLimitsOfAGoal(int goal) throws IOException {
        assertEquals(goal, load("{\"goals\": {\"battle_blitz\": " + goal + "}}").pointsGoal(EventType.BATTLE_BLITZ));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "fishing_derby|0", "fishing_derby|-1", "fishing_derby|1000001", "fishing_derby|2.5", "fishing_derby|\"50\"",
            "fishing_derby|null", "trivia|1", "scavenger_hunt|5", "FISHING_DERBY|50", "fishing|50"})
    void rejectsInvalidGoalsAndNamesTheEvent(String type, String goal) {
        String message = rejection("{\"goals\": {\"" + type + "\": " + goal + "}}");
        assertTrue(message.contains(type), message);
    }

    @Test
    void theSameRangesHoldForAConfigMadeInCode() {
        assertThrows(IllegalArgumentException.class, () -> with(9, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> with(90, Map.of("fishing_derby", 0)));
        assertThrows(IllegalArgumentException.class, () -> with(90, Map.of("trivia", 1)));
        assertEquals(1, with(90, Map.of()).pointsGoal(EventType.FISHING_DERBY));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "profile|\"vanilla\"", "profile|3", "intervalMinutes|0", "intervalMinutes|1.5", "intervalMinutes|\"60\"",
            "eventDurationMinutes|0", "eventDurationMinutes|121", "quizDurationSeconds|9", "quizDurationSeconds|7201",
            "quizDurationSeconds|90.5", "quizDurationSeconds|\"90\"", "flashDurationMinutes|5", "goals|[]", "goals|null",
            "minPlayers|0", "communityGoal|-1",
            "minTps|20.5", "minTps|NaN", "minPlayers|99999999999", "discordWebhookUrl|null",
            "discordWebhookUrl|\"https://example.com/api/webhooks/1/a\"", "intervalMinute|60"})
    void rejectsInvalidSettings(String key, String value) {
        String message = rejection("{\"" + key + "\": " + value + "}");
        assertTrue(message.contains(FILE), message);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"coins\": -1}", "{\"xp\": 0.5}", "{\"coin\": 1}", "{\"items\": []}", "{\"items\": {\"diamond\": 1}}",
            "{\"items\": {\"minecraft:Bad Id\": 1}}", "{\"items\": {\"minecraft:diamond\": 0}}"})
    void rejectsInvalidRewardsAndNamesTheTier(String reward) {
        String message = rejection("{\"rewards\": {\"shared\": {\"quiz\": " + reward + "}}}");
        assertTrue(message.contains("rewards.shared.quiz"), message);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "[]", "{", "{\"rewards\": {\"other\": {}}}",
            "{\"rewards\": {\"shared\": {\"first\": {}}}}"})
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
