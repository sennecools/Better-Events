package com.betterevents;

import net.minecraft.Util;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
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

    private static Controller controller;

    private final Path configPath = FMLPaths.CONFIGDIR.get().resolve(MOD_ID + ".json");
    private long nextTick;

    public BetterEvents() {
        IEventBus events = NeoForge.EVENT_BUS;
        events.addListener(this::registerCommands);
        events.addListener(this::serverStarted);
        events.addListener(this::serverTick);
        events.addListener(this::serverStopping);
        events.register(new Gameplay());
    }

    /** The controller of the running server, or null. */
    public static Controller controller() {
        return controller;
    }

    private void registerCommands(RegisterCommandsEvent event) {
        EventCommands.register(event.getDispatcher(), BetterEvents::controller, configPath);
    }

    private void serverStarted(ServerStartedEvent event) {
        Config config;
        try {
            config = Config.load(configPath);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read the Better-Events config", e);
        }
        Cobblemon.install();
        controller = new Controller(event.getServer(), config);
    }

    private void serverTick(ServerTickEvent.Post event) {
        long now = Util.getMillis();
        if (controller != null && now >= nextTick) {
            nextTick = now - nextTick < SECOND ? nextTick + SECOND : now + SECOND;
            controller.tick();
        }
    }

    // Players are still online here, so the rewards of a running event reach them.
    private void serverStopping(ServerStoppingEvent event) {
        if (controller != null) {
            Controller closing = controller;
            controller = null;
            closing.close();
        }
    }
}
