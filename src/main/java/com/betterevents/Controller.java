package com.betterevents;

import com.mojang.logging.LogUtils;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.common.util.FakePlayer;
import org.slf4j.Logger;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.ToIntFunction;
import java.util.random.RandomGenerator;

/** Runs at most one event at a time. Server thread only. */
public final class Controller {
    private static final Logger LOGGER = LogUtils.getLogger();

    enum Start { STARTED, ALREADY_RUNNING, NOT_IN_PROFILE, LOW_TPS }

    enum Submission { RIGHT, ALREADY, WRONG, CLOSED }

    private record Active(Round round, Config config) {
    }

    private final MinecraftServer server;
    private final Host host;
    private final RandomGenerator random;
    private final Scheduler scheduler;
    private Config config;
    // Keeps the config the event started with, so a reload cannot change the rules halfway.
    private Active active;
    private Active last;

    public Controller(MinecraftServer server, Config config) {
        this(server, config, new ServerHost(server), RandomGenerator.getDefault());
    }

    Controller(MinecraftServer server, Config config, Host host, RandomGenerator random) {
        this.server = server;
        this.config = config;
        this.host = host;
        this.random = random;
        this.scheduler = new Scheduler(random, host.now());
    }

    public MinecraftServer server() {
        return server;
    }

    /** The running event, or null. */
    public Round current() {
        return active == null ? null : active.round();
    }

    public void award(ServerPlayer player, ToIntFunction<Round> action) {
        if (!open(player)) {
            return;
        }
        int points = action.applyAsInt(current());
        if (points > 0) {
            host.feedback(player, points);
        }
    }

    /** Submits a quiz answer; CLOSED when no quiz runs, the time is over or the player is not real. */
    Submission answer(ServerPlayer player, String text) {
        return answer(player, player.getUUID(), player.getGameProfile().getName(), text);
    }

    Submission answer(ServerPlayer player, UUID id, String name, String text) {
        if (!open(player) || !current().type().flash()) {
            return Submission.CLOSED;
        }
        Round round = current();
        return switch (round.answer(id, name, text)) {
            case RIGHT -> {
                host.feedback(player, round.score(id));
                yield Submission.RIGHT;
            }
            case ALREADY -> Submission.ALREADY;
            case WRONG -> Submission.WRONG;
        };
    }

    private boolean open(ServerPlayer player) {
        Round round = current();
        return round != null && host.now() < round.endMillis() && host.real(player);
    }

    /** Called at every login, also when no event runs, because earned rewards may still be waiting. */
    void joined(ServerPlayer player) {
        if (!host.real(player)) {
            return;
        }
        // An exception in the login event would disconnect the player.
        try {
            host.joined(player);
        } catch (RuntimeException e) {
            LOGGER.error("Could not handle the login of {}", player, e);
        }
    }

    /** The event that ended most recently, or null. Older Better-UI versions read this by name. */
    Round last() {
        return last == null ? null : last.round();
    }

    /** The config the most recent event ran and paid with, or null when there is no such event. */
    Config lastConfig() {
        return last == null ? null : last.config();
    }

    // Older Better-UI versions read this by name.
    Config config() {
        return activeConfig();
    }

    /** The config the running event started with, or the loaded one when no event runs. */
    Config activeConfig() {
        return active == null ? config : active.config();
    }

    void reload(Config replacement) {
        config = replacement;
    }

    boolean allowed(EventType type) {
        return type.allowed(config.profile());
    }

    long now() {
        return host.now();
    }

    long nextStart() {
        return scheduler.nextStart(config.intervalMinutes());
    }

    /** Called once per second. */
    void tick() {
        long now = host.now();
        if (active != null) {
            if (now >= active.round().endMillis()) {
                finish();
            } else {
                host.ticked(active.round(), now);
            }
        } else if (now >= nextStart() && !startAutomatically()) {
            scheduler.postpone(now);
        }
    }

    private boolean startAutomatically() {
        if (host.players() < config.minPlayers()) {
            return false;
        }
        Optional<EventType> type = scheduler.pick(config.profile(), host::available);
        return type.isPresent() && start(type.get()) == Start.STARTED;
    }

    Start start(EventType type) {
        if (active != null) {
            return Start.ALREADY_RUNNING;
        }
        if (!allowed(type)) {
            return Start.NOT_IN_PROFILE;
        }
        if (host.tps() < config.minTps()) {
            return Start.LOW_TPS;
        }
        long now = host.now();
        long duration = config.durationMillis(type);
        Round round = new Round(type, config.profile(), now, now + duration, random);
        active = new Active(round, config);
        scheduler.started(type, now);
        BetterEvents.publishChatFilter(round.filter());
        LOGGER.info("Event {} started for {} seconds", type.id(), TimeUnit.MILLISECONDS.toSeconds(duration));
        host.started(round, config);
        return Start.STARTED;
    }

    /** Ends the running event early with rewards; false when nothing runs. */
    boolean stop() {
        if (active == null) {
            return false;
        }
        finish();
        return true;
    }

    private void finish() {
        Active done = settle();
        host.finished(done.round(), done.config());
    }

    // Clears the running event before paying, so no path can pay the same event twice.
    private Active settle() {
        Active done = active;
        active = null;
        last = done;
        Round round = done.round();
        BetterEvents.publishChatFilter(AnswerFilter.NONE);
        LOGGER.info("Event {} ended with {} ranked players", round.type().id(), round.standings().size());
        try {
            host.pay(round, done.config());
        } catch (RuntimeException e) {
            LOGGER.error("Could not pay the rewards of event {}", round.type().id(), e);
        }
        return done;
    }

    /** Server shutdown: players still get what they earned, without an announcement. */
    void close() {
        BetterEvents.publishChatFilter(AnswerFilter.NONE);
        if (active != null) {
            settle();
        }
        host.clear();
    }

    void hide(UUID player) {
        host.hide(player);
    }

    void show(UUID player) {
        host.show(player);
    }

    /** Everything the controller needs from the server and the other event classes. */
    interface Host {
        long now();

        double tps();

        int players();

        boolean available(EventType type);

        boolean real(ServerPlayer player);

        void joined(ServerPlayer player);

        void started(Round round, Config config);

        void ticked(Round round, long now);

        void feedback(ServerPlayer player, int points);

        void pay(Round round, Config config);

        void finished(Round round, Config config);

        void clear();

        void hide(UUID player);

        void show(UUID player);
    }

    private static final class ServerHost implements Host {
        private final MinecraftServer server;
        private final Presentation presentation;

        private ServerHost(MinecraftServer server) {
            this.server = server;
            this.presentation = new Presentation(server);
        }

        @Override
        public long now() {
            return System.currentTimeMillis();
        }

        @Override
        public double tps() {
            double possible = (double) TimeUnit.SECONDS.toNanos(1) / Math.max(1, server.getAverageTickTimeNanos());
            return Math.min(server.tickRateManager().tickrate(), possible);
        }

        @Override
        public int players() {
            return server.getPlayerCount();
        }

        @Override
        public boolean available(EventType type) {
            return Cobblemon.available(type);
        }

        @Override
        public boolean real(ServerPlayer player) {
            return !(player instanceof FakePlayer) && server.getPlayerList().getPlayer(player.getUUID()) == player;
        }

        @Override
        public void joined(ServerPlayer player) {
            presentation.joined(player);
            Rewards.deliverPending(player);
        }

        @Override
        public void started(Round round, Config config) {
            presentation.start(round, config);
        }

        @Override
        public void ticked(Round round, long now) {
            presentation.tick(round, now);
        }

        @Override
        public void feedback(ServerPlayer player, int points) {
            presentation.feedback(player, points);
        }

        @Override
        public void pay(Round round, Config config) {
            Rewards.pay(server, config, round);
        }

        @Override
        public void finished(Round round, Config config) {
            presentation.finish(round, config);
        }

        @Override
        public void clear() {
            presentation.clear();
        }

        @Override
        public void hide(UUID player) {
            presentation.hide(player);
        }

        @Override
        public void show(UUID player) {
            presentation.show(player);
        }
    }
}
