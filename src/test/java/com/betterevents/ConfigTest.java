package com.betterevents;

import com.betterevents.Config.Reward;
import com.betterevents.Config.Table;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.Appender;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.apache.logging.log4j.core.impl.Log4jContextFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class ConfigTest {
    private static final String FILE = "betterevents-settings.json";
    private static final String BACKUP = "betterevents-settings.json.before-1.3.0";
    private static final String TOKEN = "abc-DEF_4";
    private static final String WEBHOOK = "https://discord.com/api/webhooks/123/" + TOKEN;
    private static final FileTime LONG_AGO = FileTime.fromMillis(1_700_000_000_000L);
    private static final Reward OLD_PARTICIPATION = new Reward(50, 50, Map.of("minecraft:golden_carrot", 8));

    @TempDir
    Path dir;
    private Path file;
    private Path backup;

    private final List<String> logged = new CopyOnWriteArrayList<>();
    private final Appender appender = new AbstractAppender("config-test", null, null, true, Property.EMPTY_ARRAY) {
        @Override
        public void append(LogEvent event) {
            if (Config.class.getName().equals(event.getLoggerName())) {
                logged.add(event.getLevel() + " " + event.getMessage().getFormattedMessage());
            }
        }
    };
    private List<LoggerConfig> loggers;

    @BeforeEach
    void setUp() {
        file = dir.resolve(FILE);
        backup = dir.resolve(BACKUP);
        // The logger of Config, and so its context, only exists once that class is used.
        Config.defaults();
        appender.start();
        loggers = ((Log4jContextFactory) LogManager.getFactory()).getSelector().getLoggerContexts().stream()
                .map(context -> context.getConfiguration().getRootLogger()).toList();
        loggers.forEach(logger -> logger.addAppender(appender, null, null));
    }

    @AfterEach
    void stopCapturing() {
        loggers.forEach(logger -> logger.removeAppender(appender.getName()));
        appender.stop();
    }

    private Config load(String json) throws IOException {
        Files.writeString(file, json);
        return Config.load(dir);
    }

    private List<Path> files() throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            return files.sorted().toList();
        }
    }

    private List<String> warnings() {
        return logged.stream().filter(line -> line.startsWith("WARN ")).toList();
    }

    private String rejection(String json) throws IOException {
        String message = assertThrows(IOException.class, () -> load(json)).getMessage();
        assertTrue(message.contains(file.toString()), message);
        assertEquals(json, Files.readString(file));
        assertEquals(List.of(file), files());
        assertEquals(List.of(), logged);
        return message;
    }

    private static Config withQuizSeconds(int seconds) {
        return new Config("shared", 120, 10, seconds, 2, 100, 17.0, "", Config.defaults().rewards());
    }

    private static String tier(String name, int coins, int xp, String item, int count) {
        return "\"%s\": {\"coins\": %d, \"xp\": %d, \"items\": {\"%s\": %d}}"
                .formatted(name, coins, xp, item, count);
    }

    private static String oldTable(String prize, String participation, String community, int count) {
        return "{" + String.join(", ", tier("quiz", 150, 100, prize, 1), tier("event", 300, 150, prize, 3),
                tier("participation", 50, 50, participation, 8), tier("communityGoal", 100, 50, community, count))
                + "}";
    }

    /** What 1.1.0 and 1.2.0 write by default, and what both live servers have. */
    private static String live(String profile, String webhook) {
        return """
                {
                  "profile": "%s",
                  "intervalMinutes": 120,
                  "eventDurationMinutes": 10,
                  "quizDurationSeconds": 90,
                  "minPlayers": 2,
                  "communityGoal": 100,
                  "minTps": 17.0,
                  "discordWebhookUrl": "%s",
                  "goals": {
                    "fishing_derby": 50,
                    "type_catch_contest": 20,
                    "battle_blitz": 25,
                    "apricorn_harvest": 20
                  },
                  "rewards": {
                    "shared": %s,
                    "atm10": %s,
                    "allthemons": %s
                  }
                }
                """.formatted(profile, webhook,
                oldTable("minecraft:diamond", "minecraft:golden_carrot", "minecraft:experience_bottle", 8),
                oldTable("allthemodium:allthemodium_nugget", "minecraft:golden_carrot", "minecraft:diamond", 2),
                oldTable("cobblemon:rare_candy", "cobblemon:poke_ball", "cobblemon:great_ball", 5));
    }

    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    private static JsonObject table(JsonObject settings, String profile) {
        return settings.getAsJsonObject("rewards").getAsJsonObject(profile);
    }

    private static void addDefaultPlaces(JsonObject table, String prize) {
        table.add("first", json("{\"coins\": 500, \"xp\": 250, \"items\": {\"" + prize + "\": 5}}"));
        table.add("second", json("{\"coins\": 300, \"xp\": 150, \"items\": {\"" + prize + "\": 3}}"));
        table.add("third", json("{\"coins\": 150, \"xp\": 100, \"items\": {\"" + prize + "\": 1}}"));
    }

    private static JsonObject newParticipation(String item) {
        return json("{\"coins\": 25, \"xp\": 25, \"items\": {\"" + item + "\": 2}}");
    }

    private void assertNextLoadWritesNothing(Config config) throws IOException {
        List<Path> before = files();
        byte[] written = Files.readAllBytes(file);
        Files.setLastModifiedTime(file, LONG_AGO);

        assertEquals(config, Config.load(dir));
        assertArrayEquals(written, Files.readAllBytes(file));
        assertEquals(LONG_AGO, Files.getLastModifiedTime(file));
        assertEquals(before, files());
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
        assertEquals(Set.of("shared", "atm10", "allthemons"), config.rewards().keySet());
        String written = Files.readString(folder.resolve(FILE));
        assertFalse(json(written).has("goals"));
        assertEquals(config, Config.load(folder));
        assertEquals(written, Files.readString(folder.resolve(FILE)));
        try (Stream<Path> files = Files.list(folder)) {
            assertEquals(List.of(folder.resolve(FILE)), files.toList());
        }
        assertEquals(List.of(), logged);
    }

    @ParameterizedTest
    @CsvSource({"shared,minecraft:diamond,minecraft:golden_carrot",
            "atm10,allthemodium:allthemodium_nugget,minecraft:golden_carrot",
            "allthemons,cobblemon:rare_candy,cobblemon:poke_ball"})
    void defaultRewardsPayTheMostForFirstPlaceAndLittleForTakingPart(String profile, String prize, String small) {
        Table table = Config.defaults().rewards().get(profile);

        assertEquals(new Reward(500, 250, Map.of(prize, 5)), table.first());
        assertEquals(new Reward(300, 150, Map.of(prize, 3)), table.second());
        assertEquals(new Reward(150, 100, Map.of(prize, 1)), table.third());
        assertEquals(new Reward(25, 25, Map.of(small, 2)), table.participation());
        assertEquals(new Reward(150, 100, Map.of(prize, 1)), table.quiz());
        assertEquals(new Reward(300, 150, Map.of(prize, 3)), table.event());
    }

    @Test
    void onlyThreePlacesHaveAPrize() {
        Table table = Config.defaults().activeRewards();

        assertEquals(List.of(table.first(), table.second(), table.third()),
                List.of(table.place(1), table.place(2), table.place(3)));
        assertThrows(IllegalArgumentException.class, () -> table.place(0));
        assertThrows(IllegalArgumentException.class, () -> table.place(4));
    }

    @Test
    void missingSettingsKeepTheirDefaultsAndTheFileIsNotRewritten() throws IOException {
        String json = "{\"profile\": \"allthemons\", \"minPlayers\": 4, \"goals\": {\"fishing_derby\": 70}}";
        Config config = load(json);

        assertEquals(4, config.minPlayers());
        assertEquals(120, config.intervalMinutes());
        assertEquals(90, config.quizDurationSeconds());
        assertEquals(Config.defaults().rewards(), config.rewards());
        assertEquals(json, Files.readString(file));
        assertEquals(List.of(file), files());
        assertEquals(List.of(), logged);
    }

    @Test
    void aTableWithAPlaceReplacesTheDefaultTableOfThatProfileOnly() throws IOException {
        String json = """
                {"profile": "atm10", "rewards": {"atm10": {
                  "quiz": {"coins": 7, "items": {"minecraft:dirt": 65}}, "first": {}}}}""";
        Config config = load(json);

        assertEquals(new Reward(7, 0, Map.of("minecraft:dirt", 65)), config.activeRewards().quiz());
        assertEquals(Reward.NONE, config.activeRewards().event());
        assertEquals(Reward.NONE, config.activeRewards().participation());
        for (int place = 1; place <= 3; place++) {
            assertEquals(Reward.NONE, config.activeRewards().place(place));
        }
        assertEquals(Config.defaults().rewards().get("shared"), config.rewards().get("shared"));
        assertEquals(json, Files.readString(file));
        assertEquals(List.of(file), files());
    }

    @ParameterizedTest
    @EnumSource(EventType.class)
    void everyKindOfEventHasItsOwnLengthRewardAndCommunityGoal(EventType type) {
        Config config = Config.defaults();

        assertEquals(type.mode() == EventType.Mode.ANSWER ? 90_000 : 600_000, config.durationMillis(type));
        switch (type.mode()) {
            case ANSWER -> assertEquals(config.activeRewards().quiz(), config.goalReward(type));
            case FINISH -> assertEquals(config.activeRewards().event(), config.goalReward(type));
            case RANKING -> assertThrows(IllegalArgumentException.class, () -> config.goalReward(type));
        }
        assertEquals(type.mode() == EventType.Mode.RANKING ? 0 : 100, config.communityGoal(type));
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
    @ValueSource(strings = {"[]", "null", "5", "{\"trivia\": 1}", "{\"fishing_derby\": 0, \"battle_blitz\": \"x\"}"})
    void theGoalsOfOlderVersionsAreNotLookedAt(String goals) throws IOException {
        String json = "{\"goals\": " + goals + "}";

        assertEquals(Config.defaults(), load(json));
        assertEquals(json, Files.readString(file));
        assertEquals(List.of(), logged);
    }

    @Test
    void theSameRangesHoldForAConfigMadeInCode() {
        assertEquals(10, withQuizSeconds(10).quizDurationSeconds());
        assertThrows(IllegalArgumentException.class, () -> withQuizSeconds(9));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "profile|\"vanilla\"", "profile|3", "intervalMinutes|0", "intervalMinutes|1.5", "intervalMinutes|\"60\"",
            "eventDurationMinutes|0", "eventDurationMinutes|121", "quizDurationSeconds|9", "quizDurationSeconds|7201",
            "quizDurationSeconds|90.5", "quizDurationSeconds|\"90\"", "minPlayers|0", "communityGoal|-1",
            "minTps|20.5", "minTps|NaN", "minTps|1e99999999999", "minPlayers|99999999999", "discordWebhookUrl|null",
            "discordWebhookUrl|\"https://example.com/api/webhooks/1/a\""})
    void rejectsInvalidSettingsBeforeAnythingIsWritten(String key, String value) throws IOException {
        String message = rejection("{\"rewards\": {\"shared\": {}}, \"" + key + "\": " + value + "}");
        assertTrue(message.contains(": " + key + " must be "), message);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "{\"coins\": -1}|.coins", "{\"xp\": 0.5}|.xp", "{\"items\": []}|.items", "null|''",
            "{\"items\": {\"diamond\": 1}}|.items.diamond",
            "{\"items\": {\"minecraft:diamond\": 0}}|.items.minecraft:diamond",
            "{\"items\": {\"minecraft:Bad Id\": 1}}|.items: a key with an unusual name"})
    void rejectsInvalidRewardsAndNamesTheFullPath(String reward, String path) throws IOException {
        for (String tier : List.of("quiz", "third")) {
            String message = rejection("{\"rewards\": {\"shared\": {\"" + tier + "\": " + reward + "}}}");
            assertTrue(message.contains(": rewards.shared." + tier + path + " must be "), message);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "[]", "{", "{\"rewards\": []}", "{\"rewards\": {\"shared\": null}}"})
    void rejectsMalformedFiles(String json) throws IOException {
        rejection(json);
    }

    @Test
    void rejectsAFileThatIsNotUtf8() throws IOException {
        byte[] content = {'{', '"', (byte) 0xE9, '"', ':', '1', '}'};
        Files.write(file, content);

        assertThrows(IOException.class, () -> Config.load(dir));
        assertArrayEquals(content, Files.readAllBytes(file));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"discordWebhookUrl\": \"https://discord.com/secret\"}",
            "{\"discordWebhookUrl\": https://discord.com/secret}", "{\"https://discord.com/secret\"}",
            "{\"discordWebhookUrl\": \"\", \"https://discord.com/secret\", \"minPlayers\": 2}"})
    void webhookErrorDoesNotLeakTheUrl(String json) throws IOException {
        Files.writeString(file, json);

        for (Throwable e = assertThrows(IOException.class, () -> Config.load(dir)); e != null; e = e.getCause()) {
            assertFalse(e.toString().contains("secret"), e.toString());
        }
    }

    @Test
    void acceptsADiscordWebhook() throws IOException {
        assertEquals(WEBHOOK, load("{\"discordWebhookUrl\": \" " + WEBHOOK + " \"}").discordWebhookUrl());
    }

    @ParameterizedTest
    @ValueSource(strings = {"atm10", "allthemons"})
    void addsThePrizesToTheLiveSettingsOnce(String profile) throws IOException {
        String original = live(profile, "");
        Config config = load(original);

        assertEquals(profile, config.profile());
        assertEquals(Config.defaults().rewards(), config.rewards());
        JsonObject expected = json(original);
        addDefaultPlaces(table(expected, "shared"), "minecraft:diamond");
        addDefaultPlaces(table(expected, "atm10"), "allthemodium:allthemodium_nugget");
        addDefaultPlaces(table(expected, "allthemons"), "cobblemon:rare_candy");
        table(expected, "shared").add("participation", newParticipation("minecraft:golden_carrot"));
        table(expected, "atm10").add("participation", newParticipation("minecraft:golden_carrot"));
        table(expected, "allthemons").add("participation", newParticipation("cobblemon:poke_ball"));
        assertEquals(expected, json(Files.readString(file)));
        assertEquals(original, Files.readString(backup));
        assertEquals(List.of(file, backup), files());
        assertEquals(List.of(), warnings());
        assertNextLoadWritesNothing(config);
    }

    @Test
    void keepsEveryValueAndUnknownSettingOfTheOwner() throws IOException {
        String original = """
                {"profile": "atm10", "intervalMinutes": 45, "minPlayers": 4, "minTps": 12.50, "intervalMinute": 60,
                 "note": null, "discordWebhookUrl": "%s", "goals": {"fishing_derby": 70, "mine": null},
                 "rewards": {
                   "atm10": {"quiz": {"coins": 7, "items": {"some_mod:odd_item": 65}, "coin": null},
                             "participation": {"coins": 51, "xp": 50, "items": {"minecraft:golden_carrot": 8}},
                             "frist": {"coins": 1}, "%s": 1, "another odd key": 2},
                   "vanilla": {"quiz": null}}}
                """.formatted(WEBHOOK, WEBHOOK);
        Config config = load(original);

        assertEquals(45, config.intervalMinutes());
        assertEquals(4, config.minPlayers());
        assertEquals(WEBHOOK, config.discordWebhookUrl());
        Table defaults = Config.defaults().rewards().get("atm10");
        assertEquals(new Table(new Reward(7, 0, Map.of("some_mod:odd_item", 65)), Reward.NONE,
                new Reward(51, 50, Map.of("minecraft:golden_carrot", 8)), Reward.NONE,
                defaults.first(), defaults.second(), defaults.third()), config.activeRewards());
        assertEquals(Set.of("shared", "atm10", "allthemons"), config.rewards().keySet());

        JsonObject expected = json(original);
        addDefaultPlaces(table(expected, "atm10"), "allthemodium:allthemodium_nugget");
        String written = Files.readString(file);
        assertEquals(expected, json(written));
        assertTrue(written.contains("\"minTps\": 12.50"), written);
        assertEquals(original, Files.readString(backup));

        assertEquals(1, warnings().size(), warnings().toString());
        assertTrue(warnings().getFirst().endsWith(": intervalMinute, note, rewards.vanilla, rewards.atm10.frist, "
                + "rewards.atm10: a key with an unusual name, rewards.atm10.quiz.coin"), warnings().toString());
        assertTrue(logged.stream().noneMatch(line -> line.contains(TOKEN)), "a log line has the webhook");
        assertNextLoadWritesNothing(config);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"coins\": 51, \"xp\": 50, \"items\": {\"cobblemon:poke_ball\": 8}}",
            "{\"coins\": 50, \"xp\": 49, \"items\": {\"cobblemon:poke_ball\": 8}}",
            "{\"coins\": 50, \"xp\": 50, \"items\": {\"cobblemon:poke_ball\": 9}}",
            "{\"coins\": 50, \"xp\": 50, \"items\": {\"minecraft:golden_carrot\": 8}}",
            "{\"coins\": 50, \"xp\": 50, \"items\": {\"cobblemon:poke_ball\": 8, \"minecraft:dirt\": 1}}",
            "{\"coins\": 50, \"xp\": 50, \"items\": {\"cobblemon:poke_ball\": 8}, \"note\": null}",
            "{\"coins\": 50, \"xp\": 50}", "{}"})
    void onlyTheExactOldTakePartRewardIsReplaced(String participation) throws IOException {
        load("{\"rewards\": {\"allthemons\": {\"participation\": " + participation + "}}}");

        JsonObject table = table(json(Files.readString(file)), "allthemons");
        assertEquals(json(participation), table.get("participation"));
        assertTrue(table.has("first"));
    }

    @Test
    void aTableThatAlreadyHasAPlaceIsNotTouched() throws IOException {
        String shared = """
                {"participation": {"coins": 50, "xp": 50, "items": {"minecraft:golden_carrot": 8}},
                 "third": {"xp": 1}}""";
        Config config = load("{\"rewards\": {\"shared\": " + shared + ", \"atm10\": {}}}");

        assertEquals(new Table(Reward.NONE, Reward.NONE, OLD_PARTICIPATION, Reward.NONE, Reward.NONE, Reward.NONE,
                new Reward(0, 1, Map.of())), config.rewards().get("shared"));
        JsonObject written = json(Files.readString(file));
        assertEquals(json(shared), table(written, "shared"));
        assertEquals(Set.of("first", "second", "third"), table(written, "atm10").keySet());
        assertNextLoadWritesNothing(config);
    }

    @Test
    void theFirstBackupIsNeverReplaced() throws IOException {
        Files.writeString(backup, "the first one");
        load(live("atm10", ""));

        assertEquals("the first one", Files.readString(backup));
        assertTrue(table(json(Files.readString(file)), "atm10").has("first"));
        assertEquals(List.of(), warnings());
    }

    @Test
    void withoutABackupTheFileStaysAsItIsAndThePrizesStillCount() throws IOException {
        Files.createDirectory(backup);
        String original = live("atm10", WEBHOOK);
        Config config = load(original);

        assertEquals(Config.defaults().rewards(), config.rewards());
        assertEquals(original, Files.readString(file));
        assertEquals(List.of(file, backup), files());
        assertEquals(1, warnings().size(), warnings().toString());
        assertTrue(logged.stream().noneMatch(line -> line.contains(TOKEN)), "a log line has the webhook");
    }

    @Test
    void aFailedWriteLeavesTheFileAsItIsAndTheNextLoadTriesAgain() throws IOException {
        Path blocker = dir.resolve(FILE + ".tmp");
        Files.createDirectories(blocker.resolve("inside"));
        String original = live("allthemons", "");
        Config config = load(original);

        assertEquals(Config.defaults().rewards(), config.rewards());
        assertEquals(original, Files.readString(file));
        assertEquals(original, Files.readString(backup));
        assertEquals(1, warnings().size(), warnings().toString());

        Files.delete(blocker.resolve("inside"));
        Files.delete(blocker);
        assertEquals(config, Config.load(dir));
        assertTrue(table(json(Files.readString(file)), "allthemons").has("first"));
        assertEquals(original, Files.readString(backup));
    }

    @Test
    void theBackupAndTheNewFileKeepThePermissions() throws IOException {
        assumeTrue(Files.getFileStore(dir).supportsFileAttributeView("posix"));
        Files.writeString(file, live("atm10", WEBHOOK));
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        Config.load(dir);

        assertTrue(table(json(Files.readString(file)), "atm10").has("first"));
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)));
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(backup)));
    }

    @Test
    void aLinkedSettingsFileStaysALink() throws IOException {
        assumeTrue(Files.getFileStore(dir).supportsFileAttributeView("posix"));
        Path real = Files.createDirectory(dir.resolve("elsewhere")).resolve("events.json");
        String original = live("atm10", "");
        Files.writeString(real, original);
        Files.createSymbolicLink(file, real);
        Config.load(dir);

        assertEquals(real, Files.readSymbolicLink(file));
        assertTrue(table(json(Files.readString(real)), "atm10").has("first"));
        assertEquals(original, Files.readString(backup));
    }
}
