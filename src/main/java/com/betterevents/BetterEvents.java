package com.betterevents;

import net.minecraft.Util;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;

@Mod(value = BetterEvents.MOD_ID, dist = Dist.DEDICATED_SERVER)
public final class BetterEvents {
    public static final String MOD_ID = "betterevents";
    private static final long SECOND = 1000;

    private static volatile Controller controller;
    private static volatile AnswerFilter chatFilter = AnswerFilter.NONE;

    private final Path configDirectory = FMLPaths.CONFIGDIR.get();
    private long nextTick;

    public BetterEvents() {
        IEventBus events = NeoForge.EVENT_BUS;
        events.addListener(this::registerCommands);
        events.addListener(this::serverStarted);
        events.addListener(this::playerLoggedIn);
        events.addListener(this::playerRespawned);
        events.addListener(this::serverTick);
        events.addListener(this::serverStopping);
        events.register(new Gameplay());
    }

    /** The controller of the running server, or null. */
    public static Controller controller() {
        return controller;
    }

    /** Whether a text gives the answer of the running quiz away. Safe on any thread. */
    public static boolean hideChat(String text) {
        return text != null && chatFilter.conceals(text);
    }

    static void publishChatFilter(AnswerFilter filter) {
        chatFilter = filter;
    }

    private void registerCommands(RegisterCommandsEvent event) {
        EventCommands.register(event.getDispatcher(), BetterEvents::controller, configDirectory);
    }

    private void serverStarted(ServerStartedEvent event) {
        Config config;
        try {
            config = Config.load(configDirectory);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read the Better-Events config", e);
        }
        Cobblemon.install();
        controller = new Controller(event.getServer(), config);
    }

    private void playerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (controller != null && event.getEntity() instanceof ServerPlayer player) {
            controller.joined(player);
        }
    }

    private void playerRespawned(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && !player.isFakePlayer()
                && player.server.getPlayerList().getPlayer(player.getUUID()) == player) {
            Rewards.deliverPending(player);
        }
    }

    private void serverTick(ServerTickEvent.Post event) {
        long now = Util.getMillis();
        if (controller != null && now >= nextTick) {
            nextTick = now - nextTick < SECOND ? nextTick + SECOND : now + SECOND;
            controller.tick();
        }
    }

    // Save rewards for delivery after restart, since other mods may already have stopped.
    private void serverStopping(ServerStoppingEvent event) {
        if (controller != null) {
            Controller closing = controller;
            controller = null;
            closing.close();
        }
    }
}
