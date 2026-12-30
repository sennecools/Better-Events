package com.betterevents;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;

/** What one player's Better-UI event HUD shows; the record names are the JSON keys it parses. */
final class EventHudPayload {
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final String CLEAR = "{\"phase\":\"clear\"}";
    // Together these keep the JSON far below the 32768 characters the network accepts.
    private static final int MAX_TEXT = 256;
    private static final int MAX_ID = 128;
    private static final int MAX_NAME = 64;
    private static final int MAX_TARGETS = 24;

    private record Data(String phase, String id, String kind, String title, String icon, String task, String prize,
                        long durationMs, long remainingMs, boolean bar, boolean popup, boolean fireworks,
                        int score, int place, String prompt, int progress, int goal,
                        List<Target> targets, List<Standing> standings, String result) {
    }

    private record Target(String item, String name, boolean done) {
    }

    private record Standing(String uuid, String name, int score, String prize) {
    }

    private EventHudPayload() {
    }

    static String json(Round round, Config config, UUID viewer, long nowMillis, String phase, boolean bar,
                       boolean popup, boolean fireworks, Predicate<String> installed) {
        if (phase.equals("clear")) {
            return CLEAR;
        }
        EventType type = round.type();
        EventType.Mode mode = type.mode();
        boolean finished = phase.equals("finish");
        boolean goal = mode != EventType.Mode.RANKING;
        long duration = round.endMillis() - round.startMillis();
        int score = round.score(viewer);
        return GSON.toJson(new Data(
                phase,
                type.id() + ":" + round.startMillis(),
                kind(type),
                Presentation.displayName(type),
                icon(type),
                clip(task(round), MAX_TEXT),
                clip(prize(type, config, installed), MAX_TEXT),
                duration,
                finished ? 0 : Math.clamp(round.endMillis() - nowMillis, 0, duration),
                bar,
                popup,
                fireworks,
                score,
                score > 0 ? round.rank(viewer) : 0,
                clip(prompt(round), MAX_TEXT),
                goal ? round.progress(viewer) : 0,
                goal ? round.goal() : 0,
                mode == EventType.Mode.FINISH ? targets(round, viewer) : List.of(),
                goal ? List.of() : standings(round, config, installed),
                finished ? clip(result(round, config, viewer, installed), MAX_TEXT) : ""));
    }

    static String icon(EventType type) {
        return switch (type) {
            case SCAVENGER_HUNT -> "minecraft:spyglass";
            case FISHING_DERBY -> "minecraft:fishing_rod";
            case TRIVIA -> "minecraft:book";
            case WORD_SCRAMBLE -> "minecraft:paper";
            case VARIETY_MOB_BOUNTY -> "minecraft:iron_sword";
            case PRECISION_CRAFT -> "minecraft:crafting_table";
            // These can be started by command on a server without Cobblemon.
            case TYPE_CATCH_CONTEST -> registered("cobblemon:poke_ball", "minecraft:snowball");
            case BATTLE_BLITZ -> registered("cobblemon:ultra_ball", "minecraft:diamond_sword");
            case APRICORN_HARVEST -> registered("cobblemon:red_apricorn", "minecraft:sweet_berries");
        };
    }

    private static String kind(EventType type) {
        return switch (type) {
            case TRIVIA -> "trivia";
            case WORD_SCRAMBLE -> "scramble";
            default -> type.mode().id();
        };
    }

    private static String task(Round round) {
        return switch (round.type()) {
            case SCAVENGER_HUNT -> "Find " + round.goal() + " items, then /event submit";
            case FISHING_DERBY -> "Catch the most fish";
            case TRIVIA -> "Answer the question in chat";
            case WORD_SCRAMBLE -> "Unscramble the word in chat";
            case VARIETY_MOB_BOUNTY -> "Defeat all " + round.goal() + " mobs";
            case PRECISION_CRAFT -> "Craft or brew all " + round.goal() + " items";
            case TYPE_CATCH_CONTEST ->
                    "Catch " + Presentation.targetName(round.targets().getFirst()) + "-type Pokémon";
            case BATTLE_BLITZ -> "Win the most battles";
            case APRICORN_HARVEST -> "Pick the most apricorns and berries";
        };
    }

    private static String prize(EventType type, Config config, Predicate<String> installed) {
        Config.Reward reward = type.mode() == EventType.Mode.RANKING
                ? config.activeRewards().place(1) : config.goalReward(type);
        return EventText.reward(reward, installed);
    }

    private static String prompt(Round round) {
        return switch (round.type()) {
            case TRIVIA -> round.prompt();
            // The scrambled letters are the last word of the prompt.
            case WORD_SCRAMBLE -> round.prompt().substring(round.prompt().lastIndexOf(' ') + 1);
            default -> "";
        };
    }

    private static List<Target> targets(Round round, UUID viewer) {
        return round.targets().stream().limit(MAX_TARGETS)
                .map(target -> new Target(
                        clip(item(round.type(), target), MAX_ID),
                        clip(Presentation.targetName(target), MAX_NAME),
                        round.done(viewer, target)))
                .toList();
    }

    private static String item(EventType type, String target) {
        if (type == EventType.VARIETY_MOB_BOUNTY) {
            return registered(target + "_spawn_egg", "");
        }
        return registered(target.equals(RoundContent.BREW_TARGET) ? "minecraft:potion" : target, "");
    }

    private static String registered(String id, String otherwise) {
        return BuiltInRegistries.ITEM.containsKey(ResourceLocation.parse(id)) ? id : otherwise;
    }

    private static List<Standing> standings(Round round, Config config, Predicate<String> installed) {
        return Presentation.podium(round).stream()
                .map(entry -> new Standing(
                        entry.id().toString(),
                        clip(entry.name(), MAX_NAME),
                        entry.points(),
                        clip(EventText.reward(Rewards.earned(config, round, entry.id()), installed), MAX_TEXT)))
                .toList();
    }

    private static String result(Round round, Config config, UUID viewer, Predicate<String> installed) {
        EventType.Mode mode = round.type().mode();
        if (mode == EventType.Mode.RANKING) {
            return Presentation.podium(round).isEmpty() ? Presentation.outcome(round) : "";
        }
        if (round.score(viewer) == 0) {
            return Presentation.outcome(round);
        }
        String own = !round.reached(viewer) ? "You got " + round.progress(viewer) + " of " + round.goal() + "."
                : mode == EventType.Mode.ANSWER ? "You got it right!" : "You finished the list!";
        String reward = EventText.reward(Rewards.earned(config, round, viewer), installed);
        return reward.isEmpty() ? own : own + " Your reward: " + reward;
    }

    private static String clip(String text, int max) {
        String line = text.replaceAll("[\\p{Cc}\\u2028\\u2029]", " ");
        if (line.length() <= max) {
            return line;
        }
        int end = max - 3;
        if (Character.isHighSurrogate(line.charAt(end - 1))) {
            end--;
        }
        return line.substring(0, end) + "...";
    }
}
