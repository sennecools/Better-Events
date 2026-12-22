package com.betterevents;

import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.random.RandomGenerator;

public final class Round {
    private static final int[] QUIZ_POINTS = {10, 6, 3};
    private static final int[] SPEED_BONUS = {5, 3, 1};
    private static final int COMPLETION_POINTS = 10;
    private static final int FISH_POINTS = 5;
    private static final int TREASURE_BONUS = 10;
    private static final int KILL_POINTS = 1;
    private static final int BOUNTY_MULTIPLIER = 3;
    private static final int CATCH_POINTS = 10;
    private static final int HIGH_IV_TOTAL = 150;
    private static final int HIGH_IV_BONUS = 5;
    private static final int SHINY_BONUS = 15;
    private static final int BATTLE_POINTS = 5;
    private static final int MAX_LEVEL_BONUS = 10;
    private static final int HARVEST_POINTS = 1;
    private static final double MIN_MOVE = 0.05;
    private static final double MIN_TURN_DEGREES = 0.5;
    private static final Set<String> NON_MOBS = Set.of("minecraft:player", "minecraft:armor_stand");

    private final EventType type;
    private final long startMillis;
    private final long endMillis;
    private final String prompt;
    private final List<String> targets;
    private final RoundContent.Question question;
    private final Map<UUID, Tally> tallies = new HashMap<>();
    private final Map<String, Integer> completions = new HashMap<>();
    private long scoreSequence;

    public record Entry(UUID id, String name, int points) {
    }

    private record Cast(double x, double y, double z, float yaw, float pitch) {
        boolean differsFrom(Cast other) {
            double dx = x - other.x;
            double dy = y - other.y;
            double dz = z - other.z;
            return dx * dx + dy * dy + dz * dz >= MIN_MOVE * MIN_MOVE
                    || Math.abs(Math.IEEEremainder(yaw - other.yaw, 360)) >= MIN_TURN_DEGREES
                    || Math.abs(pitch - other.pitch) >= MIN_TURN_DEGREES;
        }
    }

    private static final class Tally {
        private final Set<String> claims = new HashSet<>();
        private String name;
        private int points;
        private long lastScored;
        private Cast lastCast;
    }

    public Round(EventType type, String profile, long startMillis, long endMillis, RandomGenerator rng) {
        if (endMillis <= startMillis) {
            throw new IllegalArgumentException("Round must end after it starts");
        }
        this.type = type;
        this.startMillis = startMillis;
        this.endMillis = endMillis;
        this.question = switch (type) {
            case TRIVIA -> RoundContent.pickOne(RoundContent.questions(profile), rng);
            case WORD_SCRAMBLE -> RoundContent.scramble(RoundContent.pickOne(RoundContent.words(profile), rng), rng);
            default -> null;
        };
        this.targets = switch (type) {
            case SCAVENGER_HUNT -> RoundContent.hunt(rng);
            case PRECISION_CRAFT -> RoundContent.crafts(rng);
            case VARIETY_MOB_BOUNTY -> List.of(RoundContent.pickOne(RoundContent.BOUNTIES, rng));
            case TYPE_CATCH_CONTEST -> List.of(RoundContent.pickOne(RoundContent.CATCH_TYPES, rng));
            default -> List.of();
        };
        this.prompt = switch (type) {
            case TRIVIA, WORD_SCRAMBLE -> question.text();
            case SCAVENGER_HUNT -> "Find and submit each listed item. The fastest players earn bonus points!";
            case FISHING_DERBY -> "Catch as many fish as you can. Treasure is worth extra, but move or look around between catches!";
            case VARIETY_MOB_BOUNTY -> "Defeat as many different mobs as you can. The bounty target is worth triple!";
            case PRECISION_CRAFT -> "Craft or brew each listed item. The fastest players earn bonus points!";
            case TYPE_CATCH_CONTEST -> "Catch different " + targets.getFirst() + "-type species. High IVs and shinies earn bonus points!";
            case BATTLE_BLITZ -> "Win as many battles as you can. Higher-level opponents are worth more!";
            case APRICORN_HARVEST -> "Harvest as many apricorns as you can!";
        };
    }

    public EventType type() {
        return type;
    }

    public long startMillis() {
        return startMillis;
    }

    public long endMillis() {
        return endMillis;
    }

    public String prompt() {
        return prompt;
    }

    public List<String> targets() {
        return targets;
    }

    public List<Entry> standings() {
        return tallies.entrySet().stream()
                .sorted(Comparator.comparingInt((Map.Entry<UUID, Tally> entry) -> entry.getValue().points).reversed()
                        .thenComparingLong(entry -> entry.getValue().lastScored))
                .map(entry -> new Entry(entry.getKey(), entry.getValue().name, entry.getValue().points))
                .toList();
    }

    public int total() {
        return tallies.values().stream().mapToInt(tally -> tally.points).sum();
    }

    public int score(UUID id) {
        Tally tally = tallies.get(id);
        return tally == null ? 0 : tally.points;
    }

    public int rank(UUID id) {
        return standings().stream().map(Entry::id).toList().indexOf(id) + 1;
    }

    public int answer(UUID id, String playerName, String text) {
        if (question == null || tallies.containsKey(id) || tallies.size() >= QUIZ_POINTS.length || !question.accepts(text)) {
            return 0;
        }
        return award(id, playerName, QUIZ_POINTS[tallies.size()]);
    }

    public int submit(UUID id, String playerName, String itemId) {
        return type == EventType.SCAVENGER_HUNT ? complete(id, playerName, itemId) : 0;
    }

    public int craft(UUID id, String playerName, String itemId) {
        return type == EventType.PRECISION_CRAFT ? complete(id, playerName, itemId) : 0;
    }

    public int fish(UUID id, String playerName, double x, double y, double z, float yaw, float pitch, boolean treasure) {
        if (type != EventType.FISHING_DERBY) {
            return 0;
        }
        Cast cast = new Cast(x, y, z, yaw, pitch);
        Tally tally = tally(id);
        if (tally.lastCast != null && !cast.differsFrom(tally.lastCast)) {
            return 0;
        }
        tally.lastCast = cast;
        return award(id, playerName, FISH_POINTS + (treasure ? TREASURE_BONUS : 0));
    }

    public int kill(UUID id, String playerName, String mobId) {
        if (type != EventType.VARIETY_MOB_BOUNTY || NON_MOBS.contains(mobId) || !claim(id, mobId)) {
            return 0;
        }
        return award(id, playerName, targets.contains(mobId) ? KILL_POINTS * BOUNTY_MULTIPLIER : KILL_POINTS);
    }

    public int capture(UUID id, String playerName, String species, Set<String> types, int ivTotal, boolean shiny) {
        if (type != EventType.TYPE_CATCH_CONTEST
                || types.stream().noneMatch(caught -> caught.equalsIgnoreCase(targets.getFirst()))
                || !claim(id, species.toLowerCase(Locale.ROOT))) {
            return 0;
        }
        return award(id, playerName, CATCH_POINTS + (ivTotal >= HIGH_IV_TOTAL ? HIGH_IV_BONUS : 0) + (shiny ? SHINY_BONUS : 0));
    }

    public int battle(UUID id, String playerName, int ownLevel, int opponentLevel) {
        if (type != EventType.BATTLE_BLITZ) {
            return 0;
        }
        return award(id, playerName, BATTLE_POINTS + Math.clamp((long) opponentLevel - ownLevel, 0, MAX_LEVEL_BONUS));
    }

    public int harvest(UUID id, String playerName) {
        return type == EventType.APRICORN_HARVEST ? award(id, playerName, HARVEST_POINTS) : 0;
    }

    private int complete(UUID id, String playerName, String targetId) {
        if (!targets.contains(targetId) || !claim(id, targetId)) {
            return 0;
        }
        int place = completions.merge(targetId, 1, Integer::sum) - 1;
        return award(id, playerName, COMPLETION_POINTS + (place < SPEED_BONUS.length ? SPEED_BONUS[place] : 0));
    }

    private boolean claim(UUID id, String key) {
        return tally(id).claims.add(key);
    }

    private Tally tally(UUID id) {
        return tallies.computeIfAbsent(id, unused -> new Tally());
    }

    private int award(UUID id, String playerName, int points) {
        Tally tally = tally(id);
        tally.name = Objects.requireNonNull(playerName);
        tally.points += points;
        tally.lastScored = ++scoreSequence;
        return points;
    }
}
