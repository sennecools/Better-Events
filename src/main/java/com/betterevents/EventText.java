package com.betterevents;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;

/** Everything players read about what to do, how it counts and what it pays. */
final class EventText {
    static final String HAND_IN_RULES = "One of each is taken. Renamed or enchanted items only count in your hand.";
    private static final int MAX_BAR_QUESTION = 55;

    private EventText() {
    }

    static String task(Round round) {
        return switch (round.type()) {
            case WORD_SCRAMBLE, TRIVIA -> round.prompt();
            case SCAVENGER_HUNT -> "Find the " + round.goal() + " items, then use /event submit";
            case PRECISION_CRAFT -> "Craft or brew the " + round.goal() + " items on the list";
            case VARIETY_MOB_BOUNTY -> "Defeat the " + round.goal() + " mobs on the list";
            case FISHING_DERBY, TYPE_CATCH_CONTEST, BATTLE_BLITZ, APRICORN_HARVEST ->
                    activity(round) + ": score " + Presentation.points(round.goal());
        };
    }

    /** The task of a scavenger hunt on a screen that has its own hand-in button. */
    static String screenTask(Round round) {
        return "Find these " + round.goal() + " items and hand them in here";
    }

    static String how(EventType type) {
        return switch (type) {
            case WORD_SCRAMBLE -> "Type only the word in chat. Nobody else sees a right answer.";
            case TRIVIA -> "Type only the answer in chat. Nobody else sees a right answer.";
            case SCAVENGER_HUNT -> "Hold or carry the items and use /event submit. " + HAND_IN_RULES;
            case PRECISION_CRAFT -> "Craft each item yourself during the event. "
                    + "Brew the potion too and take it out of the stand yourself.";
            case VARIETY_MOB_BOUNTY -> "Each mob on the list counts once. You must land the last hit.";
            case FISHING_DERBY -> "5 points per catch, 15 for treasure. Move or look around between catches.";
            case TYPE_CATCH_CONTEST -> "Each species counts once: 10 points, more for high IVs and shinies.";
            case BATTLE_BLITZ -> "5 points per win, up to 10 more against a higher level. "
                    + "Wild Pokémon count too, but catching one is not a win.";
            case APRICORN_HARVEST -> "1 point for each apricorn or berry plant you pick.";
        };
    }

    static String about(EventType type) {
        return switch (type) {
            case WORD_SCRAMBLE -> "Put the letters in the right order and type the word in chat.";
            case TRIVIA -> "Type the answer to a question in chat.";
            case SCAVENGER_HUNT -> "Find the items on a list and hand them in.";
            case PRECISION_CRAFT -> "Craft the items on a list and brew a potion.";
            case VARIETY_MOB_BOUNTY -> "Defeat every mob on a list once.";
            case FISHING_DERBY -> "Catch fish and treasure for points.";
            case TYPE_CATCH_CONTEST -> "Catch different Pokémon of one type for points.";
            case BATTLE_BLITZ -> "Win Pokémon battles for points.";
            case APRICORN_HARVEST -> "Pick apricorns and berries for points.";
        };
    }

    static String bar(Round round, UUID player, long nowMillis) {
        String text = round.reached(player) ? reached(round.type()) : open(round, round.progress(player) + "/" + round.goal());
        return text + " - " + Presentation.countdown(round.endMillis() - nowMillis);
    }

    static String goalUnit(EventType type) {
        return switch (type) {
            case WORD_SCRAMBLE, TRIVIA -> "answer";
            case SCAVENGER_HUNT, PRECISION_CRAFT -> "items";
            case VARIETY_MOB_BOUNTY -> "mobs";
            case FISHING_DERBY, TYPE_CATCH_CONTEST, BATTLE_BLITZ, APRICORN_HARVEST -> "points";
        };
    }

    static String length(long millis) {
        long seconds = Presentation.secondsLeft(millis);
        long minutes = seconds / 60;
        long rest = seconds % 60;
        if (minutes == 0 || minutes == 1 && rest > 0) {
            return counted(seconds, "second");
        }
        return rest == 0 ? counted(minutes, "minute") : counted(minutes, "minute") + " " + counted(rest, "second");
    }

    static String reward(Config.Reward reward, Predicate<String> installed) {
        return amounts(payable(reward, installed));
    }

    /** Only what Rewards can pay is promised: coins and XP need their mod, items must be registered. */
    static Config.Reward payable(Config.Reward reward, Predicate<String> installed) {
        Map<String, Integer> items = new LinkedHashMap<>(reward.items());
        items.keySet().removeIf(id -> BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(id)).isEmpty());
        return new Config.Reward(installed.test("simpleeconomy") ? reward.coins() : 0,
                installed.test("betterleveling") ? reward.xp() : 0, items);
    }

    /** The words for a reward that {@link #payable} returned. */
    static String amounts(Config.Reward payable) {
        List<String> parts = new ArrayList<>();
        if (payable.coins() > 0) {
            parts.add(counted(payable.coins(), "coin"));
        }
        if (payable.xp() > 0) {
            parts.add(String.format(Locale.ROOT, "%,d XP", payable.xp()));
        }
        payable.items().forEach((id, count) -> parts.add(count + "x "
                + BuiltInRegistries.ITEM.get(ResourceLocation.parse(id)).getDescription().getString()));
        return String.join(", ", parts);
    }

    private static String open(Round round, String progress) {
        return switch (round.type()) {
            case WORD_SCRAMBLE -> round.prompt() + ": type the word in chat";
            case TRIVIA -> round.prompt().length() <= MAX_BAR_QUESTION
                    ? round.prompt() + " Type the answer in chat"
                    : "Trivia: type the answer in chat (/event shows the question)";
            case SCAVENGER_HUNT -> "Find the items, then /event submit: " + progress;
            case PRECISION_CRAFT -> "Craft or brew the list: " + progress;
            case VARIETY_MOB_BOUNTY -> "Defeat the mobs on the list: " + progress;
            case FISHING_DERBY, TYPE_CATCH_CONTEST, BATTLE_BLITZ, APRICORN_HARVEST ->
                    activity(round) + ": " + progress + " points";
        };
    }

    private static String activity(Round round) {
        return switch (round.type()) {
            case FISHING_DERBY -> "Catch fish";
            case TYPE_CATCH_CONTEST -> "Catch " + Presentation.targetName(round.targets().getFirst()) + "-type Pokémon";
            case BATTLE_BLITZ -> "Win battles";
            case APRICORN_HARVEST -> "Harvest apricorns or berries";
            default -> throw new IllegalArgumentException(round.type() + " is not a points event");
        };
    }

    private static String reached(EventType type) {
        return type.flash() ? "You got it! Reward when the round ends" : "Goal reached! Reward when the event ends";
    }

    private static String counted(long amount, String unit) {
        return String.format(Locale.ROOT, "%,d %s%s", amount, unit, amount == 1 ? "" : "s");
    }
}
