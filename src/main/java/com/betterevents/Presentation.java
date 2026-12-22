package com.betterevents;

import it.unimi.dsi.fastutil.ints.IntList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.BossEvent;
import net.minecraft.world.entity.EntityEvent;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.FireworkExplosion;
import net.minecraft.world.item.component.Fireworks;

/** Main thread only. */
public final class Presentation {
    private static final int PODIUM_SIZE = 3;
    private static final int CUE_SECONDS = 10;
    private static final int TITLE_CUE_SECONDS = 3;
    private static final int MAX_SUBTITLE = 45;
    private static final double FIREWORK_RANGE = 64.0;

    private record Bar(ServerPlayer player, ServerBossEvent event) {
        void remove() {
            event.removePlayer(player);
        }
    }

    private final MinecraftServer server;
    private final Map<UUID, Bar> bars = new HashMap<>();
    private final Set<UUID> hidden = new HashSet<>();
    private Round round;
    private long now;
    private int lastCue;

    public Presentation(MinecraftServer server) {
        this.server = Objects.requireNonNull(server, "server");
    }

    public void start(Round started, Config config) {
        removeBars();
        round = started;
        now = started.startMillis();
        lastCue = CUE_SECONDS + 1;

        String name = displayName(started.type());
        broadcast(prefix().append(Component.literal(name + " has started! ").withStyle(ChatFormatting.GOLD))
            .append(Component.literal(instructions(started)).withStyle(ChatFormatting.WHITE)));
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!hidden.contains(player.getUUID())) {
                title(player, Component.literal(name).withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD),
                    Component.literal(subtitle(started.prompt())).withStyle(ChatFormatting.YELLOW), 10, 60, 20);
                player.playNotifySound(SoundEvents.NOTE_BLOCK_BELL.value(), SoundSource.MASTER, 0.7F, 1.2F);
                updateBar(player);
            }
        }
        Discord.started(started, config);
    }

    public void tick(Round active, long nowMillis) {
        round = active;
        now = nowMillis;
        Set<UUID> online = server.getPlayerList().getPlayers().stream()
            .map(ServerPlayer::getUUID).collect(Collectors.toSet());
        bars.keySet().retainAll(online);

        OptionalInt cue = cue(active.endMillis() - nowMillis, lastCue);
        cue.ifPresent(second -> lastCue = second);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!hidden.contains(player.getUUID())) {
                updateBar(player);
                cue.ifPresent(second -> playCue(player, second));
            }
        }
    }

    public void feedback(ServerPlayer player, int points) {
        if (round == null || points <= 0) {
            return;
        }
        UUID id = player.getUUID();
        player.displayClientMessage(Component.literal("+" + points(points)).withStyle(ChatFormatting.GREEN)
            .append(Component.literal("  #" + round.rank(id) + "  " + points(round.score(id)) + " total")
                .withStyle(ChatFormatting.GRAY)), true);
        player.playNotifySound(SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.MASTER, 0.35F, 1.4F);
        if (!hidden.contains(id)) {
            updateBar(player);
        }
    }

    public void finish(Round finished, Config config) {
        removeBars();
        round = null;

        MutableComponent results = prefix()
            .append(Component.literal(displayName(finished.type()) + " is over!").withStyle(ChatFormatting.GOLD));
        List<Round.Entry> podium = podium(finished);
        if (podium.isEmpty()) {
            results.append(Component.literal(" Nobody scored this time.").withStyle(ChatFormatting.GRAY));
        }
        for (Round.Entry entry : podium) {
            results.append(Component.literal("\n #" + finished.rank(entry.id()) + " ").withStyle(ChatFormatting.YELLOW))
                .append(Component.literal(entry.name()).withStyle(ChatFormatting.WHITE))
                .append(Component.literal(" - " + points(entry.points())).withStyle(ChatFormatting.GRAY));
        }
        broadcast(results);

        for (Round.Entry entry : podium) {
            ServerPlayer winner = server.getPlayerList().getPlayer(entry.id());
            if (finished.rank(entry.id()) == 1 && winner != null) {
                celebrate(winner);
            }
        }
        Discord.finished(finished, config);
    }

    public void clear() {
        removeBars();
        hidden.clear();
        round = null;
    }

    public void hide(UUID id) {
        hidden.add(id);
        Bar bar = bars.remove(id);
        if (bar != null) {
            bar.remove();
        }
    }

    public void show(UUID id) {
        hidden.remove(id);
        ServerPlayer player = server.getPlayerList().getPlayer(id);
        if (round != null && player != null) {
            updateBar(player);
        }
    }

    static List<Round.Entry> podium(Round round) {
        return round.standings().stream().filter(entry -> entry.points() > 0).limit(PODIUM_SIZE).toList();
    }

    static String instructions(Round round) {
        return switch (round.type()) {
            case SCAVENGER_HUNT, PRECISION_CRAFT, VARIETY_MOB_BOUNTY -> round.prompt() + "\n"
                + round.targets().stream().map(Presentation::targetName).collect(Collectors.joining(", "));
            default -> round.prompt();
        };
    }

    static String targetName(String id) {
        return id.equals(RoundContent.BREW_TARGET) ? "Potion of Healing II" : titleCase(id.substring(id.indexOf(':') + 1));
    }

    static String subtitle(String prompt) {
        return prompt.length() <= MAX_SUBTITLE ? prompt : "See chat for details";
    }

    static String displayName(EventType type) {
        return titleCase(type.id());
    }

    private static String titleCase(String id) {
        return Arrays.stream(id.split("_"))
            .map(word -> word.substring(0, 1).toUpperCase(Locale.ROOT) + word.substring(1))
            .collect(Collectors.joining(" "));
    }

    static String points(int points) {
        return points == 1 ? "1 point" : points + " points";
    }

    static long secondsLeft(long remainingMillis) {
        return Math.max(0, Math.ceilDiv(remainingMillis, 1000L));
    }

    static String countdown(long remainingMillis) {
        long seconds = secondsLeft(remainingMillis);
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    static String barText(Round round, UUID player, long nowMillis) {
        int rank = round.rank(player);
        return displayName(round.type()) + " | " + countdown(round.endMillis() - nowMillis)
            + " | " + (rank == 0 ? "Unranked" : "#" + rank) + " | " + points(round.score(player));
    }

    static float progress(Round round, long nowMillis) {
        double fraction = (double) (round.endMillis() - nowMillis) / (round.endMillis() - round.startMillis());
        return (float) Math.clamp(fraction, 0.0, 1.0);
    }

    static BossEvent.BossBarColor color(Round round, long nowMillis) {
        if (secondsLeft(round.endMillis() - nowMillis) <= CUE_SECONDS) {
            return BossEvent.BossBarColor.RED;
        }
        return progress(round, nowMillis) <= 0.25F ? BossEvent.BossBarColor.YELLOW : BossEvent.BossBarColor.GREEN;
    }

    static OptionalInt cue(long remainingMillis, int lastCue) {
        long seconds = secondsLeft(remainingMillis);
        return seconds > 0 && seconds < lastCue ? OptionalInt.of((int) seconds) : OptionalInt.empty();
    }

    private void updateBar(ServerPlayer player) {
        Component name = Component.literal(barText(round, player.getUUID(), now));
        Bar bar = bars.get(player.getUUID());
        // Respawning and relogging replace the ServerPlayer instance.
        if (bar != null && bar.player() != player) {
            bar.remove();
            bar = null;
        }
        if (bar == null) {
            bar = new Bar(player, new ServerBossEvent(name, color(round, now), BossEvent.BossBarOverlay.PROGRESS));
            bar.event().setProgress(progress(round, now));
            bar.event().addPlayer(player);
            bars.put(player.getUUID(), bar);
            return;
        }
        bar.event().setName(name);
        bar.event().setColor(color(round, now));
        bar.event().setProgress(progress(round, now));
    }

    private void removeBars() {
        bars.values().forEach(Bar::remove);
        bars.clear();
    }

    private void playCue(ServerPlayer player, int second) {
        player.playNotifySound(SoundEvents.NOTE_BLOCK_HAT.value(), SoundSource.MASTER, 0.6F,
            second <= TITLE_CUE_SECONDS ? 1.6F : 1.0F);
        if (second <= TITLE_CUE_SECONDS) {
            title(player, Component.literal(Integer.toString(second)).withStyle(ChatFormatting.RED),
                Component.empty(), 0, 15, 5);
        }
    }

    private void broadcast(Component message) {
        server.getPlayerList().broadcastSystemMessage(message, false);
    }

    private static MutableComponent prefix() {
        return Component.literal("[Events] ").withStyle(ChatFormatting.AQUA);
    }

    private static void title(ServerPlayer player, Component title, Component subtitle, int in, int stay, int out) {
        player.connection.send(new ClientboundSetTitlesAnimationPacket(in, stay, out));
        player.connection.send(new ClientboundSetSubtitleTextPacket(subtitle));
        player.connection.send(new ClientboundSetTitleTextPacket(title));
    }

    private static void celebrate(ServerPlayer winner) {
        if (winner.isSpectator() || winner.isInvisible()) {
            return;
        }
        winner.playNotifySound(SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.MASTER, 0.7F, 1.0F);
        burst(winner, 0.0, 6.0, 0.0, FireworkExplosion.Shape.LARGE_BALL, IntList.of(0xFFD700, 0xFFA500));
        burst(winner, 3.0, 5.0, 2.0, FireworkExplosion.Shape.STAR, IntList.of(0x55FFFF, 0xFFFFFF));
        burst(winner, -3.0, 5.0, -2.0, FireworkExplosion.Shape.BURST, IntList.of(0xFF55FF, 0x55FF55));
    }

    // Packets only: a rocket that exists on the server would damage everything near it.
    private static void burst(ServerPlayer winner, double dx, double dy, double dz,
                              FireworkExplosion.Shape shape, IntList colors) {
        ServerLevel level = winner.serverLevel();
        ItemStack stack = new ItemStack(Items.FIREWORK_ROCKET);
        stack.set(DataComponents.FIREWORKS,
            new Fireworks(1, List.of(new FireworkExplosion(shape, colors, IntList.of(), true, true))));
        FireworkRocketEntity rocket = new FireworkRocketEntity(level,
            winner.getX() + dx, winner.getY() + dy, winner.getZ() + dz, stack);
        ClientboundBundlePacket packet = new ClientboundBundlePacket(List.of(
            new ClientboundAddEntityPacket(rocket, 0, BlockPos.containing(rocket.position())),
            new ClientboundSetEntityDataPacket(rocket.getId(), rocket.getEntityData().getNonDefaultValues()),
            new ClientboundEntityEventPacket(rocket, EntityEvent.FIREWORKS_EXPLODE),
            new ClientboundRemoveEntitiesPacket(rocket.getId())));
        for (ServerPlayer viewer : level.players()) {
            if (viewer.distanceToSqr(rocket) <= FIREWORK_RANGE * FIREWORK_RANGE) {
                viewer.connection.send(packet);
            }
        }
    }
}
