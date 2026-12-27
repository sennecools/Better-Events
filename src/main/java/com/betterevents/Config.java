package com.betterevents;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.mojang.logging.LogUtils;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Stream;

public record Config(
        String profile,
        int intervalMinutes,
        int eventDurationMinutes,
        int quizDurationSeconds,
        int minPlayers,
        int communityGoal,
        double minTps,
        String discordWebhookUrl,
        Map<String, Table> rewards) {

    static final String FILE = "betterevents-settings.json";
    static final String BACKUP = "betterevents-settings.json.before-1.3.0";
    static final int MAX_INTERVAL_MINUTES = 10_080;
    static final String ROOT = "";
    /** What taking part paid by default up to 1.2.0, for each profile. */
    static final Map<String, Reward> OLD_PARTICIPATION = Map.of(
            "shared", new Reward(50, 50, Map.of("minecraft:golden_carrot", 8)),
            "atm10", new Reward(50, 50, Map.of("minecraft:golden_carrot", 8)),
            "allthemons", new Reward(50, 50, Map.of("cobblemon:poke_ball", 8)));

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    /** For rewriting a file as it is: an unknown setting can be null and must stay. */
    private static final Gson RAW_GSON = GSON.newBuilder().serializeNulls().create();
    private static final int MIN_QUIZ_SECONDS = 10;
    private static final int MAX_ITEM_COUNT = 2_304;
    private static final long MAX_AMOUNT = 1_000_000_000L;
    private static final Pattern WEBHOOK = Pattern.compile(
            "https://(?:(?:ptb|canary)\\.)?discord(?:app)?\\.com/api/(?:v\\d+/)?webhooks/\\d+/[\\w-]+");
    private static final Pattern PLAIN_KEY = Pattern.compile("[A-Za-z0-9_:.-]{1,64}");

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

    public record Table(Reward quiz, Reward event, Reward participation, Reward communityGoal,
                        Reward first, Reward second, Reward third) {
        public Reward place(int place) {
            return switch (place) {
                case 1 -> first;
                case 2 -> second;
                case 3 -> third;
                default -> throw new IllegalArgumentException("There is no prize for place " + place);
            };
        }
    }

    public Table activeRewards() {
        return rewards.get(profile);
    }

    /** The full reward for everyone who finishes the list or has the right answer; points events pay places instead. */
    public Reward goalReward(EventType type) {
        return switch (type.mode()) {
            case ANSWER -> activeRewards().quiz();
            case FINISH -> activeRewards().event();
            case RANKING -> throw new IllegalArgumentException(type.id() + " pays places and has no goal");
        };
    }

    /** The shared points everyone needs together, 0 for events without a community bonus. */
    public int communityGoal(EventType type) {
        return type.mode() == EventType.Mode.RANKING ? 0 : communityGoal;
    }

    public long durationMillis(EventType type) {
        return type.flash() ? quizDurationSeconds * 1_000L : eventDurationMinutes * 60_000L;
    }

    public static Config defaults() {
        Map<String, Table> rewards = new LinkedHashMap<>();
        rewards.put("shared", defaultTable(
                "minecraft:diamond", "minecraft:golden_carrot", Map.of("minecraft:experience_bottle", 8)));
        rewards.put("atm10", defaultTable(
                "allthemodium:allthemodium_nugget", "minecraft:golden_carrot", Map.of("minecraft:diamond", 2)));
        rewards.put("allthemons", defaultTable(
                "cobblemon:rare_candy", "cobblemon:poke_ball", Map.of("cobblemon:great_ball", 5)));
        return new Config("shared", 120, 10, 90, 2, 100, 17.0, "", rewards);
    }

    private static Table defaultTable(String prize, String participation, Map<String, Integer> communityGoal) {
        return new Table(new Reward(150, 100, Map.of(prize, 1)), new Reward(300, 150, Map.of(prize, 3)),
                new Reward(25, 25, Map.of(participation, 2)), new Reward(100, 50, communityGoal),
                new Reward(500, 250, Map.of(prize, 5)), new Reward(300, 150, Map.of(prize, 3)),
                new Reward(150, 100, Map.of(prize, 1)));
    }

    /** Reads the settings file; a missing one is first made from the 1.0.0 file, or else from the defaults. */
    public static Config load(Path directory) throws IOException {
        Path file = directory.resolve(FILE);
        if (Files.notExists(file)) {
            create(file, directory.resolve(LegacyConfig.FILE));
        }
        byte[] original = Files.readAllBytes(file);
        JsonElement settings = parse(file, original);
        JsonElement migrated = migrate(settings);
        Set<String> unknown = new LinkedHashSet<>();
        Config config = build(file, migrated, json -> read(json, unknown::add));
        if (!migrated.equals(settings)) {
            save(file, original, migrated);
        }
        if (!unknown.isEmpty()) {
            LOGGER.warn("{} has settings that Better-Events does not know and ignores: {}",
                    file, String.join(", ", unknown));
        }
        return config;
    }

    private static void create(Path file, Path legacy) throws IOException {
        boolean convert = !Files.notExists(legacy);
        Config config = convert
                ? build(legacy, parse(legacy, Files.readAllBytes(legacy)), LegacyConfig::convert) : defaults();
        Files.createDirectories(file.toAbsolutePath().getParent());
        write(file, text(GSON, config), file);
        if (convert) {
            LOGGER.info("Converted {} to {}; the old file stays as it is and is no longer read", legacy, file);
        }
    }

    private static JsonElement parse(Path file, byte[] content) throws IOException {
        try {
            CharSequence text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(content));
            return JsonParser.parseString(text.toString());
        } catch (CharacterCodingException e) {
            throw new IOException("Invalid config " + file + ": not UTF-8 text", e);
        } catch (JsonParseException e) {
            // Gson ends its message with a path that repeats keys, and a badly pasted webhook can end up as a key.
            throw new IOException("Invalid config " + file + ": " + e.getMessage().replaceFirst("(?s) path \\$.*", ""));
        }
    }

    private static Config build(Path file, JsonElement json, Function<JsonElement, Config> reader) throws IOException {
        try {
            return reader.apply(json);
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid config " + file + ": " + e.getMessage(), e);
        }
    }

    /** A copy in which every table from before 1.3.0, one without any place, has the prizes of 1.3.0. */
    private static JsonElement migrate(JsonElement settings) {
        JsonElement migrated = settings.deepCopy();
        if (migrated instanceof JsonObject root && root.get("rewards") instanceof JsonObject tables) {
            defaults().rewards().forEach((profile, defaults) -> {
                if (tables.get(profile) instanceof JsonObject table
                        && Stream.of("first", "second", "third").noneMatch(table::has)) {
                    if (GSON.toJsonTree(OLD_PARTICIPATION.get(profile)).equals(table.get("participation"))) {
                        table.add("participation", GSON.toJsonTree(defaults.participation()));
                    }
                    table.add("first", GSON.toJsonTree(defaults.first()));
                    table.add("second", GSON.toJsonTree(defaults.second()));
                    table.add("third", GSON.toJsonTree(defaults.third()));
                }
            });
        }
        return migrated;
    }

    /** Keeps the first original for a return to 1.2.0 and rewrites the file; without that backup it stays as it is. */
    private static void save(Path file, byte[] original, JsonElement migrated) {
        Path backup = file.resolveSibling(BACKUP);
        try {
            if (Files.notExists(backup, LinkOption.NOFOLLOW_LINKS)) {
                write(backup, original, file);
            } else if (!Files.isRegularFile(backup, LinkOption.NOFOLLOW_LINKS)) {
                throw new FileAlreadyExistsException(backup.toString(), null, "not a regular file");
            }
            write(file.toRealPath(), text(RAW_GSON, migrated), file);
            LOGGER.info("Added the prizes for 1st, 2nd and 3rd place to {}; to go back to 1.2.0, restore {}",
                    file, backup);
        } catch (IOException e) {
            LOGGER.warn("Could not add the prizes for 1st, 2nd and 3rd place to {}, using them without saving: {}",
                    file, e.toString());
        }
    }

    private static byte[] text(Gson gson, Object content) {
        return (gson.toJson(content) + "\n").getBytes(StandardCharsets.UTF_8);
    }

    /** Replaces a file in one step, with the permissions of the model file if that exists. */
    private static void write(Path file, byte[] content, Path model) throws IOException {
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            Files.deleteIfExists(temporary);
            try (FileChannel channel = FileChannel.open(temporary,
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                if (Files.exists(model)) {
                    copyPermissions(model, temporary);
                }
                Channels.newOutputStream(channel).write(content);
                channel.force(true);
            }
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static void copyPermissions(Path from, Path to) throws IOException {
        PosixFileAttributeView source = Files.getFileAttributeView(from, PosixFileAttributeView.class);
        PosixFileAttributeView target = Files.getFileAttributeView(to, PosixFileAttributeView.class);
        if (source != null && target != null) {
            target.setPermissions(source.readAttributes().permissions());
        }
    }

    private static Config read(JsonElement settings, Consumer<String> unknown) {
        JsonObject known = GSON.toJsonTree(defaults()).getAsJsonObject();
        // The points goals of 1.1.0 and 1.2.0 may stay in the file, but nothing reads them any more.
        known.add("goals", JsonNull.INSTANCE);
        JsonObject root = overlay(ROOT, known, settings, unknown);
        return new Config(string(root, "profile"), integer(root, "intervalMinutes"),
                integer(root, "eventDurationMinutes"), integer(root, "quizDurationSeconds"),
                integer(root, "minPlayers"), integer(root, "communityGoal"),
                number(ROOT, root, "minTps").doubleValue(), string(root, "discordWebhookUrl").strip(),
                tables(root.get("rewards"), unknown, (profile, table) -> table(profile, table, unknown)));
    }

    /** The default tables, in which a table that is in the file replaces the one of that profile. */
    static Map<String, Table> tables(JsonElement json, Consumer<String> unknown,
                                     BiFunction<String, JsonElement, Table> reader) {
        Map<String, Table> tables = new LinkedHashMap<>(defaults().rewards());
        known("rewards", json, tables.keySet(), unknown)
                .forEach((profile, table) -> tables.put(profile, reader.apply(profile, table)));
        return tables;
    }

    private static Table table(String profile, JsonElement json, Consumer<String> unknown) {
        String path = "rewards." + profile;
        JsonObject table = tiers(path, json, unknown,
                "quiz", "event", "participation", "communityGoal", "first", "second", "third");
        return new Table(reward(path, table, "quiz", unknown), reward(path, table, "event", unknown),
                reward(path, table, "participation", unknown), reward(path, table, "communityGoal", unknown),
                reward(path, table, "first", unknown), reward(path, table, "second", unknown),
                reward(path, table, "third", unknown));
    }

    /** A reward table in which every tier that is left out pays nothing. */
    static JsonObject tiers(String path, JsonElement json, Consumer<String> unknown, String... tiers) {
        JsonObject none = new JsonObject();
        for (String tier : tiers) {
            none.add(tier, GSON.toJsonTree(Reward.NONE));
        }
        return overlay(path, none, json, unknown);
    }

    static Reward reward(String path, JsonObject table, String tier, Consumer<String> unknown) {
        String rewardPath = at(path, tier);
        JsonObject none = GSON.toJsonTree(Reward.NONE).getAsJsonObject();
        JsonObject reward = overlay(rewardPath, none, table.get(tier), unknown);
        String itemsPath = at(rewardPath, "items");
        JsonObject items = object(itemsPath, reward.get("items"));
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String id : items.keySet()) {
            if (id.indexOf(':') < 1 || ResourceLocation.tryParse(id) == null) {
                throw invalid(at(itemsPath, id), "must be a namespace:item id");
            }
            counts.put(id, (int) amount(itemsPath, items, id, 1, MAX_ITEM_COUNT));
        }
        return new Reward(amount(rewardPath, reward, "coins", 0, MAX_AMOUNT),
                amount(rewardPath, reward, "xp", 0, MAX_AMOUNT), counts);
    }

    static long amount(String path, JsonObject json, String key, long min, long max) {
        long value = whole(path, json, key);
        range(at(path, key), value, min, max);
        return value;
    }

    static JsonObject overlay(String path, JsonObject defaults, JsonElement json, Consumer<String> unknown) {
        known(path, json, defaults.keySet(), unknown).forEach(defaults::add);
        return defaults;
    }

    /** The known settings in an object; the path of every other one goes to the consumer. */
    private static Map<String, JsonElement> known(String path, JsonElement json, Set<String> expected,
                                                  Consumer<String> unknown) {
        Map<String, JsonElement> known = new LinkedHashMap<>();
        object(path, json).asMap().forEach((key, value) -> {
            if (expected.contains(key)) {
                known.put(key, value);
            } else {
                unknown.accept(at(path, key));
            }
        });
        return known;
    }

    static void refuse(String path) {
        throw invalid(path, "is not a known setting");
    }

    private static JsonObject object(String path, JsonElement json) {
        if (json instanceof JsonObject object) {
            return object;
        }
        throw invalid(path.equals(ROOT) ? "the file" : path, "must be an object");
    }

    static String string(JsonObject root, String key) {
        if (root.get(key) instanceof JsonPrimitive value && value.isString()) {
            return value.getAsString();
        }
        throw invalid(key, "must be a string");
    }

    static BigDecimal number(String path, JsonObject json, String key) {
        if (json.get(key) instanceof JsonPrimitive value && value.isNumber()) {
            try {
                return value.getAsBigDecimal();
            } catch (NumberFormatException e) {
                throw invalid(at(path, key), "must be a number in range");
            }
        }
        throw invalid(at(path, key), "must be a number");
    }

    private static long whole(String path, JsonObject json, String key) {
        try {
            return number(path, json, key).longValueExact();
        } catch (ArithmeticException e) {
            throw invalid(at(path, key), "must be a whole number in range");
        }
    }

    static int integer(JsonObject root, String key) {
        return (int) amount(ROOT, root, key, Integer.MIN_VALUE, Integer.MAX_VALUE);
    }

    /** Names a setting in a message; an odd key could be a pasted webhook, so that one is not repeated. */
    private static String at(String path, String key) {
        if (!PLAIN_KEY.matcher(key).matches()) {
            return (path.equals(ROOT) ? "" : path + ": ") + "a key with an unusual name";
        }
        return path.equals(ROOT) ? key : path + "." + key;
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
