package com.betterevents;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.ModList;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/** The Events tab of Better-UI, which finds these methods by reflection. Server thread only. */
public final class EventsApi {
    private static final int TOP_SIZE = 5;
    private static final int PRIZE_PLACES = 3;
    private static final int TAKE_PART = 0;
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
            addLast(json, controller.lastConfig(), last, player, installed);
        }
        return json;
    }

    /** The event types that can start on this server. */
    static List<EventType> playable(Controller controller) {
        return Arrays.stream(EventType.values()).filter(controller::allowed).filter(Cobblemon::available).toList();
    }

    private static void addRound(JsonObject json, Controller controller, Round round, UUID player,
                                 Predicate<String> installed) {
        EventType type = round.type();
        EventType.Mode mode = type.mode();
        Config config = controller.activeConfig();
        long left = round.endMillis() - controller.now();
        json.addProperty("id", type.id());
        json.addProperty("round", Long.toString(round.startMillis()));
        json.addProperty("title", Presentation.displayName(type));
        json.addProperty("mode", mode.id());
        json.addProperty("remaining", Presentation.secondsLeft(left));
        json.addProperty("duration", Presentation.secondsLeft(round.endMillis() - round.startMillis()));
        json.addProperty("task", EventText.task(round));
        json.addProperty("how", how(type));
        if (type == EventType.SCAVENGER_HUNT) {
            json.addProperty("screenTask", EventText.screenTask(round));
            json.addProperty("screenHow", EventText.HAND_IN_RULES);
        }
        json.addProperty("objective", Presentation.instructions(round, config, installed));

        json.addProperty("score", round.score(player));
        int rank = round.rank(player);
        if (rank > 0) {
            json.addProperty("rank", rank);
        }
        List<Round.Entry> standings = round.standings();
        json.add("top", top(standings));
        json.addProperty("scorers", standings.size());
        round.ahead(player).ifPresent(next -> {
            JsonObject ahead = new JsonObject();
            ahead.addProperty("place", next.place());
            ahead.addProperty("points", next.points());
            json.add("ahead", ahead);
        });
        int communityGoal = config.communityGoal(type);
        if (communityGoal > 0) {
            JsonObject community = new JsonObject();
            community.addProperty("points", round.total());
            community.addProperty("goal", communityGoal);
            json.add("community", community);
        }
        if (mode != EventType.Mode.RANKING) {
            json.addProperty("goal", round.goal());
            json.addProperty("progress", round.progress(player));
            json.addProperty("goalUnit", EventText.goalUnit(type));
            json.addProperty("reached", round.reached(player));
        }
        if (mode == EventType.Mode.FINISH) {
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

        // Better-UI up to 3.6.0 shows this as the reward for everyone who reaches the goal.
        if (mode != EventType.Mode.RANKING) {
            json.addProperty("reward", EventText.reward(config.goalReward(type), installed));
        }
        if (mode != EventType.Mode.ANSWER) {
            json.addProperty("partReward", EventText.reward(config.activeRewards().participation(), installed));
        }
    }

    private static void addLast(JsonObject json, Config config, Round last, UUID player, Predicate<String> installed) {
        EventType.Mode mode = last.type().mode();
        List<Round.Entry> standings = last.standings();
        json.addProperty("lastTitle", Presentation.displayName(last.type()));
        json.addProperty("lastMode", mode.id());
        JsonArray top = top(standings);
        for (int index = 0; index < top.size(); index++) {
            JsonObject row = top.get(index).getAsJsonObject();
            row.addProperty("place", index + 1);
            if (mode != EventType.Mode.RANKING) {
                row.addProperty("won", last.reached(standings.get(index).id()));
            }
        }
        json.add("lastTop", top);
        if (mode != EventType.Mode.RANKING) {
            json.addProperty("lastWinners", standings.stream().filter(entry -> last.reached(entry.id())).count());
            return;
        }
        json.addProperty("lastScorers", standings.size());
        int score = last.score(player);
        if (score > 0) {
            json.addProperty("lastRank", last.rank(player));
            json.addProperty("lastScore", score);
            JsonObject earned = parts(EventText.payable(Rewards.earned(config, last, player), installed));
            if (earned != null) {
                json.add("lastReward", earned);
            }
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
        JsonArray rewards = new JsonArray();
        boolean idle = round == null;
        List<EventType.Mode> modes = idle
                ? List.of(EventType.Mode.RANKING, EventType.Mode.FINISH, EventType.Mode.ANSWER)
                : List.of(round.type().mode());
        for (EventType.Mode mode : modes) {
            for (RewardRow row : rewardRows(config, mode, idle)) {
                addReward(rewards, mode, row, installed);
            }
        }
        return rewards;
    }

    /** One line of the reward list; the place is null when the reward does not depend on it. */
    private record RewardRow(String name, Integer place, Config.Reward reward) {
    }

    // Older Better-UI versions show the idle rows of all modes in one list, so there each name says which events it is for.
    private static List<RewardRow> rewardRows(Config config, EventType.Mode mode, boolean idle) {
        Config.Table table = config.activeRewards();
        List<RewardRow> rows = new ArrayList<>();
        switch (mode) {
            case RANKING -> {
                for (int place = 1; place <= PRIZE_PLACES; place++) {
                    String name = EventText.ordinal(place) + " place";
                    rows.add(new RewardRow(idle ? "Points events: " + name : name, place, table.place(place)));
                }
                rows.add(new RewardRow(idle ? "Points events: take part" : "Take part", TAKE_PART, table.participation()));
            }
            case FINISH -> {
                rows.add(new RewardRow(idle ? "Lists: finish everything" : "Finish the list", null, table.event()));
                rows.add(new RewardRow(idle ? "Lists: take part" : "Take part", TAKE_PART, table.participation()));
                addCommunityGoal(rows, idle ? "Lists: community goal" : "Community goal", config);
            }
            case ANSWER -> {
                rows.add(new RewardRow(idle ? "Quizzes: right answer" : "Right answer", null, table.quiz()));
                addCommunityGoal(rows, idle ? "Quizzes: community goal" : "Community goal", config);
            }
        }
        return rows;
    }

    private static void addCommunityGoal(List<RewardRow> rows, String name, Config config) {
        int goal = config.communityGoal();
        if (goal > 0) {
            rows.add(new RewardRow(name + " (" + goal + " points)", null, config.activeRewards().communityGoal()));
        }
    }

    private static void addReward(JsonArray rewards, EventType.Mode mode, RewardRow reward, Predicate<String> installed) {
        Config.Reward payable = EventText.payable(reward.reward(), installed);
        String value = EventText.amounts(payable);
        if (value.isEmpty()) {
            return;
        }
        JsonObject row = row(reward.name(), value);
        JsonObject parts = parts(payable);
        if (parts != null) {
            row.add("parts", parts);
        }
        row.addProperty("mode", mode.id());
        if (reward.place() != null) {
            row.addProperty("place", reward.place());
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
                row.addProperty("mode", type.mode().id());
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
