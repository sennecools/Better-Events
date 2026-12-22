package com.betterevents;

import com.mojang.logging.LogUtils;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.ModList;
import org.slf4j.Logger;

import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.ToIntBiFunction;

/** Optional Cobblemon integration; subscriptions last for the JVM and look up the live controller. */
public final class Cobblemon {

    private static final Logger LOG = LogUtils.getLogger();
    private static final String MOD_ID = "cobblemon";

    private static boolean attempted;
    private static volatile boolean captures;
    private static volatile boolean battles;

    private Cobblemon() {
    }

    public static synchronized void install() {
        if (attempted || !ModList.get().isLoaded(MOD_ID)) {
            return;
        }
        attempted = true;
        captures = hook("capture", CobblemonHooks::onCapture, Cobblemon::captured);
        battles = hook("battle", CobblemonHooks::onVictory, Cobblemon::won);
    }

    public static boolean available(EventType type) {
        return switch (type) {
            case TYPE_CATCH_CONTEST -> captures;
            case BATTLE_BLITZ -> battles;
            case APRICORN_HARVEST -> ModList.get().isLoaded(MOD_ID);
            default -> true;
        };
    }

    private static <T> boolean hook(String name, Hook<T> hook, Consumer<T> handler) {
        ClassLoader loader = Cobblemon.class.getClassLoader();
        try {
            hook.install(className -> Class.forName(className, false, loader), handler);
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            LOG.error("Cobblemon {} events are unavailable: unsupported Cobblemon API", name, e);
            return false;
        }
    }

    private static void captured(CobblemonHooks.Capture capture) {
        award(server -> (ServerPlayer) capture.player(), (round, player) -> round.capture(
                player.getUUID(), player.getGameProfile().getName(),
                capture.species(), capture.types(), capture.ivTotal(), capture.shiny()));
    }

    private static void won(CobblemonHooks.Victory victory) {
        award(server -> server.getPlayerList().getPlayer(victory.player()), (round, player) -> round.battle(
                player.getUUID(), player.getGameProfile().getName(),
                victory.ownLevel(), victory.opponentLevel()));
    }

    private static void award(Function<MinecraftServer, ServerPlayer> find, ToIntBiFunction<Round, ServerPlayer> score) {
        Controller controller = BetterEvents.controller();
        if (controller == null) {
            return;
        }
        MinecraftServer server = controller.server();
        server.execute(() -> {
            ServerPlayer player = find.apply(server);
            if (player != null) {
                controller.award(player, round -> score.applyAsInt(round, player));
            }
        });
    }

    @FunctionalInterface
    private interface Hook<T> {
        void install(CobblemonHooks.Classes classes, Consumer<T> sink) throws ReflectiveOperationException;
    }
}
