package com.betterevents;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import com.mojang.logging.LogUtils;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

/** The /event command. */
final class EventCommands {
    static final int LISTED = 5;
    private static final int OP_LEVEL = 2;
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final SimpleCommandExceptionType NOT_READY =
            new SimpleCommandExceptionType(Component.literal("Events are not available until the server has started."));

    private EventCommands() {
    }

    static void register(CommandDispatcher<CommandSourceStack> dispatcher, Supplier<Controller> controller,
                         Path configPath) {
        dispatcher.register(literal("event")
                .executes(context -> status(context.getSource(), ready(controller)))
                .then(literal("status")
                        .executes(context -> status(context.getSource(), ready(controller))))
                .then(literal("submit")
                        .executes(context -> submit(context.getSource(), ready(controller))))
                .then(literal("hide")
                        .executes(context -> hide(context.getSource(), ready(controller))))
                .then(literal("show")
                        .executes(context -> show(context.getSource(), ready(controller))))
                .then(startCommand(controller))
                .then(literal("stop")
                        .requires(EventCommands::operator)
                        .executes(context -> stop(context.getSource(), ready(controller))))
                .then(literal("reload")
                        .requires(EventCommands::operator)
                        .executes(context -> reload(context.getSource(), ready(controller), configPath))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> startCommand(Supplier<Controller> controller) {
        return literal("start")
                .requires(EventCommands::operator)
                .then(argument("type", StringArgumentType.word())
                        .suggests((context, builder) -> {
                            Controller running = ready(controller);
                            return SharedSuggestionProvider.suggest(Arrays.stream(EventType.values())
                                    .filter(running::allowed)
                                    .map(EventType::id), builder);
                        })
                        .executes(context -> start(context.getSource(), ready(controller),
                                StringArgumentType.getString(context, "type"))));
    }

    private static boolean operator(CommandSourceStack source) {
        return source.hasPermission(OP_LEVEL);
    }

    private static Controller ready(Supplier<Controller> controller) throws CommandSyntaxException {
        Controller running = controller.get();
        if (running == null) {
            throw NOT_READY.create();
        }
        return running;
    }

    private static int status(CommandSourceStack source, Controller controller) {
        ServerPlayer player = source.getPlayer();
        for (String line : status(controller, player == null ? null : player.getUUID())) {
            source.sendSuccess(() -> Component.literal(line), false);
        }
        return 1;
    }

    static List<String> status(Controller controller, UUID viewer) {
        List<String> lines = new ArrayList<>();
        Round current = controller.current();
        if (current != null) {
            long left = current.endMillis() - controller.now();
            lines.add(Presentation.displayName(current.type()) + ", " + Presentation.countdown(left) + " left");
            lines.add(Presentation.instructions(current));
            int goal = controller.config().communityGoal();
            if (goal > 0) {
                lines.add("Community goal: " + current.total() + "/" + goal);
            }
            lines.addAll(leaderboard(current, viewer));
            return lines;
        }
        long wait = controller.nextStart() - controller.now();
        lines.add(wait > 0
                ? "No event is running. Next attempt in " + Presentation.countdown(wait) + "."
                : "No event is running. The next one starts any moment.");
        Round last = controller.last();
        if (last != null) {
            lines.add(last.standings().isEmpty()
                    ? "Last event: " + Presentation.displayName(last.type()) + ", nobody scored."
                    : "Last event: " + Presentation.displayName(last.type()) + ", champion " + last.standings().getFirst().name() + ".");
            lines.addAll(leaderboard(last, viewer));
        }
        return lines;
    }

    private static List<String> leaderboard(Round round, UUID viewer) {
        List<String> lines = new ArrayList<>();
        List<Round.Entry> standings = round.standings();
        for (Round.Entry entry : standings.subList(0, Math.min(LISTED, standings.size()))) {
            lines.add("  " + round.rank(entry.id()) + ". " + entry.name() + ": " + Presentation.points(entry.points()));
        }
        if (viewer != null && round.rank(viewer) > LISTED) {
            lines.add("  You are " + round.rank(viewer) + " with " + Presentation.points(round.score(viewer)));
        }
        return lines;
    }

    private static int submit(CommandSourceStack source, Controller controller) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        if (controller.current() == null) {
            source.sendFailure(Component.literal("No event is running."));
            return 0;
        }
        int points = Gameplay.submit(controller, player);
        if (points == 0) {
            source.sendFailure(Component.literal("Nothing to submit. Renamed, enchanted or filled items only count when held."));
        }
        return points;
    }

    private static int hide(CommandSourceStack source, Controller controller) throws CommandSyntaxException {
        controller.hide(source.getPlayerOrException().getUUID());
        source.sendSuccess(() -> Component.literal("Event display hidden. Use /event show to bring it back."), false);
        return 1;
    }

    private static int show(CommandSourceStack source, Controller controller) throws CommandSyntaxException {
        controller.show(source.getPlayerOrException().getUUID());
        source.sendSuccess(() -> Component.literal("Event display shown."), false);
        return 1;
    }

    private static int start(CommandSourceStack source, Controller controller, String id) {
        Optional<EventType> type = EventType.parse(id);
        if (type.isEmpty()) {
            source.sendFailure(Component.literal("There is no event " + id + "."));
            return 0;
        }
        String problem = switch (controller.start(type.get())) {
            case STARTED -> null;
            case ALREADY_RUNNING -> "An event is already running. Stop it first with /event stop.";
            case NOT_IN_PROFILE -> Presentation.displayName(type.get()) + " is not part of the configured profile.";
            case LOW_TPS -> "The server TPS is too low to start an event.";
        };
        if (problem != null) {
            source.sendFailure(Component.literal(problem));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("Started " + Presentation.displayName(type.get()) + "."), true);
        return 1;
    }

    private static int stop(CommandSourceStack source, Controller controller) {
        if (!controller.stop()) {
            source.sendFailure(Component.literal("No event is running."));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("Event stopped and rewards paid."), true);
        return 1;
    }

    private static int reload(CommandSourceStack source, Controller controller, Path configPath) {
        try {
            controller.reload(Config.load(configPath));
        } catch (IOException e) {
            LOGGER.error("Could not reload the Better-Events config", e);
            source.sendFailure(Component.literal("Config not reloaded, previous settings kept: " + e.getMessage()));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("Better-Events config reloaded. A running event keeps its settings."),
                true);
        return 1;
    }
}
