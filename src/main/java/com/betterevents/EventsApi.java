package com.betterevents;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.ModList;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/** The Events tab of Better-UI, which finds these methods by reflection. Server thread only. */
public final class EventsApi {
    private static final int TOP_SIZE = 5;
    private static final int MAX_ITEM_KINDS = 8;
    private static final int MAX_ID_LENGTH = 128;

    private EventsApi() {
    }

    /** The whole "events" section as JSON, or null while no controller runs. */
    public static String snapshot(ServerPlayer player) {
        Controller controller = BetterEvents.controller();
        return controller == null ? null
                : snapshot(controller, player.getUUID(), ModList.get()::isLoaded).toString();
    }

    /** Submits an answer without showing it to anybody: "right", "already", "wrong" or "closed". */
    public static String answer(ServerPlayer player, String text) {
        Controller controller = BetterEvents.controller();
        return key(controller == null ? Controller.Submission.CLOSED : controller.answer(player, text));
    }

    static JsonObject snapshot(Controller controller, UUID player, Predicate<String> installed) {
        JsonObject json = new JsonObject();
        Round round = controller.current();
        Round last = controller.last();
        if (round != null) {
            addRound(json, controller, round, player, installed);
        } else {
            json.addProperty("next", Presentation.secondsLeft(controller.nextStart() - controller.now()));
            // Only while idle, because the next quiz can pick the same word again.
            if (last != null && last.type().flash()) {
                json.addProperty("lastAnswer", last.solution());
            }
        }
        json.addProperty("canSubmit", round != null && round.type() == EventType.SCAVENGER_HUNT);
        json.add("rewards", rewards(controller.activeConfig(), round, installed));
        json.add("types", types(controller, round == null));
        if (last != null) {
            json.addProperty("lastTitle", Presentation.displayName(last.type()));
            json.add("lastTop", top(last.standings()));
        }
        return json;
    }

    /** The event types that can start on this server. */
    static List<EventType> playable(Controller controller) {
        return Arrays.stream(EventType.values()).filter(controller::allowed).filter(Cobblemon::available).toList();
    }

    /** Whether the goal is to finish the list of targets. */
    static boolean checklist(EventType type) {
        return switch (type) {
            case SCAVENGER_HUNT, PRECISION_CRAFT, VARIETY_MOB_BOUNTY -> true;
            default -> false;
        };
    }

    private static void addRound(JsonObject json, Controller controller, Round round, UUID player,
                                 Predicate<String> installed) {
        EventType type = round.type();
        Config config = controller.activeConfig();
        long left = round.endMillis() - controller.now();
        json.addProperty("id", type.id());
        json.addProperty("round", Long.toString(round.startMillis()));
        json.addProperty("title", Presentation.displayName(type));
        json.addProperty("remaining", Presentation.secondsLeft(left));
        json.addProperty("duration", Presentation.secondsLeft(round.endMillis() - round.startMillis()));
        json.addProperty("task", EventText.task(round));
        json.addProperty("how", how(type));
        if (type == EventType.SCAVENGER_HUNT) {
            json.addProperty("screenTask", EventText.screenTask(round));
            json.addProperty("screenHow", EventText.HAND_IN_RULES);
        }
        json.addProperty("objective", Presentation.instructions(round));

        json.addProperty("score", round.score(player));
        int rank = round.rank(player);
        if (rank > 0) {
            json.addProperty("rank", rank);
        }
        List<Round.Entry> standings = round.standings();
        json.add("top", top(standings));
        json.addProperty("scorers", standings.size());
        if (config.communityGoal() > 0) {
            JsonObject community = new JsonObject();
            community.addProperty("points", round.total());
            community.addProperty("goal", config.communityGoal());
            json.add("community", community);
        }
        json.addProperty("goal", round.goal());
        json.addProperty("progress", round.progress(player));
        json.addProperty("goalUnit", EventText.goalUnit(type));
        json.addProperty("reached", round.reached(player));
        if (checklist(type)) {
            json.add("steps", steps(round, player));
        }

        json.addProperty("canAnswer", type.flash() && left > 0 && !round.reached(player));
        Round.Attempt attempt = round.lastAttempt(player);
        if (attempt != null) {
            JsonObject answer = new JsonObject();
            answer.addProperty("result", key(attempt.verdict()));
            answer.addProperty("count", attempt.count());
            json.add("answer", answer);
        }

        json.addProperty("reward", EventText.reward(config.goalReward(type), installed));
        if (!type.flash()) {
            json.addProperty("partReward", EventText.reward(config.activeRewards().participation(), installed));
        }
    }

    // Unlike a chat player, the reader of the tab also has an answer box.
    private static String how(EventType type) {
        return switch (type) {
            case WORD_SCRAMBLE -> "Type the word in the answer box, or only the word in chat. Nobody else sees a right answer.";
            case TRIVIA -> "Type the answer in the answer box, or only the answer in chat. Nobody else sees a right answer.";
            default -> EventText.how(type);
        };
    }

    private static JsonArray steps(Round round, UUID player) {
        JsonArray steps = new JsonArray();
        for (String target : round.targets()) {
            steps.add(step(round.type(), target, round.done(player, target)));
        }
        return steps;
    }

    static JsonObject step(EventType type, String target, boolean done) {
        JsonObject step = new JsonObject();
        step.addProperty("name", Presentation.targetName(target));
        step.addProperty("done", done);
        String id = sentId(target);
        if (id != null) {
            step.addProperty("kind", kind(type, target));
            step.addProperty("id", id);
        }
        return step;
    }

    /** The full namespace:path, or null when it is malformed or too long to send. */
    private static String sentId(String id) {
        ResourceLocation parsed = ResourceLocation.tryParse(id);
        return parsed == null || parsed.toString().length() > MAX_ID_LENGTH ? null : parsed.toString();
    }

    private static String kind(EventType type, String target) {
        if (target.equals(RoundContent.BREW_TARGET)) {
            return "potion";
        }
        return type == EventType.VARIETY_MOB_BOUNTY ? "entity" : "item";
    }

    private static JsonArray top(List<Round.Entry> standings) {
        JsonArray top = new JsonArray();
        standings.stream().limit(TOP_SIZE)
                .forEach(entry -> top.add(row(entry.name(), Integer.toString(entry.points()))));
        return top;
    }

    private static JsonArray rewards(Config config, Round round, Predicate<String> installed) {
        Config.Table table = config.activeRewards();
        JsonArray rewards = new JsonArray();
        if (round == null) {
            addReward(rewards, "Word Scramble and Trivia", table.quiz(), installed);
            addReward(rewards, "Other events: reach the goal", table.event(), installed);
            addReward(rewards, "Other events: take part", table.participation(), installed);
        } else if (round.type().flash()) {
            addReward(rewards, "Right answer", config.goalReward(round.type()), installed);
        } else {
            addReward(rewards, "Reach the goal", config.goalReward(round.type()), installed);
            addReward(rewards, "Take part", table.participation(), installed);
        }
        if (config.communityGoal() > 0) {
            addReward(rewards, "Community goal (" + config.communityGoal() + " points)", table.communityGoal(), installed);
        }
        return rewards;
    }

    private static void addReward(JsonArray rewards, String name, Config.Reward reward, Predicate<String> installed) {
        Config.Reward payable = EventText.payable(reward, installed);
        String value = EventText.amounts(payable);
        if (value.isEmpty()) {
            return;
        }
        JsonObject row = row(name, value);
        JsonObject parts = parts(payable);
        if (parts != null) {
            row.add("parts", parts);
        }
        rewards.add(row);
    }

    /** The amounts of a payable reward, or null when they cannot all be sent. */
    static JsonObject parts(Config.Reward payable) {
        if (payable.items().size() > MAX_ITEM_KINDS) {
            return null;
        }
        JsonObject parts = new JsonObject();
        if (payable.coins() > 0) {
            parts.addProperty("coins", payable.coins());
        }
        if (payable.xp() > 0) {
            parts.addProperty("xp", payable.xp());
        }
        JsonArray items = new JsonArray();
        for (Map.Entry<String, Integer> entry : payable.items().entrySet()) {
            String id = sentId(entry.getKey());
            if (id == null) {
                return null;
            }
            JsonObject item = new JsonObject();
            item.addProperty("id", id);
            item.addProperty("count", entry.getValue());
            items.add(item);
        }
        parts.add("items", items);
        return parts;
    }

    private static JsonArray types(Controller controller, boolean explained) {
        JsonArray types = new JsonArray();
        for (EventType type : playable(controller)) {
            JsonObject row = new JsonObject();
            row.addProperty("name", Presentation.displayName(type));
            if (explained) {
                row.addProperty("id", type.id());
                row.addProperty("about", EventText.about(type));
            }
            types.add(row);
        }
        return types;
    }

    private static JsonObject row(String name, String value) {
        JsonObject row = new JsonObject();
        row.addProperty("name", name);
        row.addProperty("value", value);
        return row;
    }

    private static String key(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
