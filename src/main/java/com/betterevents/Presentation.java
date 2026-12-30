package com.betterevents;

import it.unimi.dsi.fastutil.ints.IntList;
import java.util.ArrayList;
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
import java.util.function.Predicate;
import java.util.stream.Collectors;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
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
import net.neoforged.fml.ModList;

/** Main thread only. */
public final class Presentation {
    private static final int PODIUM_SIZE = 3;
    private static final int CUE_SECONDS = 10;
    private static final int TITLE_CUE_SECONDS = 3;
    private static final int MAX_SUBTITLE = 45;
    private static final long JOIN_DELAY_MILLIS = 2_000;
    private static final double FIREWORK_RANGE = 64.0;
    private static final String START = "start";
    private static final String UPDATE = "update";
    private static final String FINISH = "finish";
    private static final String CLEAR_JSON = "{\"phase\":\"clear\"}";
    // Better-UI draws its icon in place of the text with this insertion; other clients show the text.
    private static final String ICON_INSTEAD = "betterui:icon-instead:";

    /** The event bar and pop-up that Better-UI draws on the client. */
    interface Hud {
        boolean canShow(ServerPlayer player);

        /** False when nothing was sent. */
        boolean show(ServerPlayer player, String json);
    }

    private record Shown(ServerPlayer player, String state) {
    }

    private record Bar(ServerPlayer player, ServerBossEvent event) {
        void remove() {
            event.removePlayer(player);
        }
    }

    private final MinecraftServer server;
    private final NoticePreferences notices;
    private final Hud hud;
    private final Map<UUID, Bar> bars = new HashMap<>();
    // Players whose client draws the event itself, with what it was last told.
    private final Map<UUID, Shown> huds = new HashMap<>();
    // Only used without the notice settings of Better-UI; Better-UI 3.5.0 and older read this field by name.
    private final Set<UUID> hidden = new HashSet<>();
    // Login times of players who may still see the loading screen, which swallows titles.
    private final Map<UUID, Long> joins = new HashMap<>();
    private Round round;
    private Config config;
    private long now;
    private int lastCue;

    public Presentation(MinecraftServer server) {
        this(server, NoticePreferences.BETTER_UI);
    }

    Presentation(MinecraftServer server, NoticePreferences notices) {
        this(server, notices, BetterUi.EVENT_HUD);
    }

    Presentation(MinecraftServer server, NoticePreferences notices, Hud hud) {
        this.server = Objects.requireNonNull(server, "server");
        this.notices = Objects.requireNonNull(notices, "notices");
        this.hud = Objects.requireNonNull(hud, "hud");
    }

    public void start(Round started, Config startConfig) {
        removeBars();
        round = started;
        config = startConfig;
        now = started.startMillis();
        lastCue = CUE_SECONDS + 1;
        joins.values().removeIf(joinedMillis -> loaded(joinedMillis, now));

        Component message = announcement(started, startConfig, false, now, ModList.get()::isLoaded);
        Component line = startLine(started, false);
        server.getPlayerList().broadcastSystemMessage(message, player -> {
            if (joins.containsKey(player.getUUID()) || !wantsChat(player)) {
                return null;
            }
            return hasHudBar(player) ? line : message;
        }, false);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!joins.containsKey(player.getUUID())) {
                display(player, START);
            }
        }
        Discord.started(started, startConfig);
    }

    /** Call at every login, also when no event runs; a running event is shown once the client has loaded. */
    void joined(ServerPlayer player) {
        joins.put(player.getUUID(), System.currentTimeMillis());
        // A new connection starts without the event, also when the player was back before the next tick.
        huds.remove(player.getUUID());
    }

    public void tick(Round active, long nowMillis) {
        round = active;
        now = nowMillis;
        Set<UUID> online = server.getPlayerList().getPlayers().stream()
            .map(ServerPlayer::getUUID).collect(Collectors.toSet());
        bars.keySet().retainAll(online);
        huds.keySet().retainAll(online);
        joins.keySet().retainAll(online);

        OptionalInt cue = cue(active.endMillis() - nowMillis, lastCue);
        cue.ifPresent(second -> lastCue = second);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            UUID id = player.getUUID();
            Long joinedMillis = joins.get(id);
            if (joinedMillis != null) {
                if (loaded(joinedMillis, nowMillis)) {
                    joins.remove(id);
                    if (wantsChat(player)) {
                        player.sendSystemMessage(hasHudBar(player) ? startLine(active, true)
                            : announcement(active, config, true, nowMillis, ModList.get()::isLoaded));
                    }
                    display(player, UPDATE);
                }
            } else {
                refresh(player);
                if (cue.isPresent() && wantsPopup(player)) {
                    playCue(player, cue.getAsInt());
                }
            }
        }
    }

    public void feedback(ServerPlayer player, int points) {
        if (round == null || points <= 0) {
            return;
        }
        if (answersPlayer(round.type()) || notices.wants(player, NoticePreferences.PROGRESS, true)) {
            player.displayClientMessage(Component.literal(feedbackText(round, player.getUUID(), points))
                .withStyle(ChatFormatting.GREEN), true);
            player.playNotifySound(SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.MASTER, 0.35F, 1.4F);
        }
        refreshNow(player);
    }

    // Points here only come from a quiz answer or /event submit, which takes items, so they are always confirmed.
    private static boolean answersPlayer(EventType type) {
        return type.flash() || type == EventType.SCAVENGER_HUNT;
    }

    public void finish(Round finished, Config finishedConfig) {
        removeBars();
        round = finished;
        config = finishedConfig;
        joins.values().removeIf(joinedMillis -> loaded(joinedMillis, System.currentTimeMillis()));
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (joins.containsKey(player.getUUID())) {
                clearHud(player);
            } else {
                showHud(player, FINISH);
            }
        }
        huds.clear();
        round = null;
        config = null;

        Predicate<String> installed = ModList.get()::isLoaded;
        Component results = results(finished, finishedConfig, installed);
        server.getPlayerList().broadcastSystemMessage(results, player -> wantsChat(player) ? results : null, false);
        if (finished.type().mode() == EventType.Mode.RANKING) {
            tellOwnResults(finished, finishedConfig, installed);
        }

        for (Round.Entry entry : podium(finished)) {
            ServerPlayer winner = server.getPlayerList().getPlayer(entry.id());
            if (finished.rank(entry.id()) == 1 && winner != null) {
                celebrate(winner);
            }
        }
        Discord.finished(finished, finishedConfig);
    }

    // This line is about a reward, so like the payment lines it does not follow the chat switch.
    private void tellOwnResults(Round finished, Config finishedConfig, Predicate<String> installed) {
        for (Round.Entry entry : scorers(finished)) {
            ServerPlayer player = server.getPlayerList().getPlayer(entry.id());
            if (player != null) {
                player.sendSystemMessage(prefix().append(Component.literal(
                    EventText.ownResult(finishedConfig, finished, entry.id(), installed)).withStyle(ChatFormatting.GREEN)));
            }
        }
    }

    public void clear() {
        removeBars();
        server.getPlayerList().getPlayers().forEach(this::clearHud);
        huds.clear();
        hidden.clear();
        joins.clear();
        round = null;
        config = null;
    }

    public void hide(UUID id) {
        chooseDisplay(id, false);
    }

    public void show(UUID id) {
        chooseDisplay(id, true);
    }

    private void chooseDisplay(UUID id, boolean on) {
        ServerPlayer player = server.getPlayerList().getPlayer(id);
        if (player == null) {
            return;
        }
        if (notices.available()) {
            // Both without looking at their state, which can be mixed or overruled by "Only the important ones".
            notices.set(player, NoticePreferences.POPUP, on);
            notices.set(player, NoticePreferences.BAR, on);
        } else if (on) {
            hidden.remove(id);
        } else {
            hidden.add(id);
        }
        if (round != null) {
            refreshNow(player);
        } else if (!on) {
            // The result of the last event may still be on the screen.
            hud.show(player, CLEAR_JSON);
        }
    }

    private boolean wantsPopup(ServerPlayer player) {
        return notices.wants(player, NoticePreferences.POPUP, !hidden.contains(player.getUUID()));
    }

    private boolean wantsBar(ServerPlayer player) {
        return notices.wants(player, NoticePreferences.BAR, !hidden.contains(player.getUUID()));
    }

    private boolean wantsChat(ServerPlayer player) {
        return notices.wants(player, NoticePreferences.CHAT, true);
    }

    private boolean wantsFireworks(ServerPlayer player) {
        return notices.wants(player, NoticePreferences.FIREWORKS, true);
    }

    static List<Round.Entry> podium(Round round) {
        return scorers(round).stream().limit(PODIUM_SIZE).toList();
    }

    private static List<Round.Entry> scorers(Round round) {
        return round.standings().stream().filter(entry -> entry.points() > 0).toList();
    }

    static MutableComponent announcement(Round round, Config config, boolean joining, long nowMillis,
                                         Predicate<String> installed) {
        MutableComponent message = iconPrefix(round.type())
            .append(Component.literal(displayName(round.type()) + (joining ? " is running!" : " has started!"))
                .withStyle(ChatFormatting.GOLD))
            .append(Component.literal("\n" + assignment(round)).withStyle(ChatFormatting.WHITE))
            .append(Component.literal("\n" + EventText.how(round.type())).withStyle(ChatFormatting.GRAY));
        for (String line : rewardLines(round.type(), config, installed)) {
            message.append(Component.literal("\n" + line).withStyle(ChatFormatting.GREEN));
        }
        String time = joining
            ? countdown(round.endMillis() - nowMillis) + " left."
            : "Lasts " + EventText.length(round.endMillis() - round.startMillis()) + ".";
        return message.append(Component.literal("\n" + time + " ").withStyle(ChatFormatting.YELLOW)).append(
            openButton("[Open event]", ChatFormatting.AQUA, true));
    }

    /** The short form for a player whose event bar keeps the task on screen. */
    static MutableComponent startLine(Round round, boolean joining) {
        return iconPrefix(round.type())
            .append(Component.literal(displayName(round.type())).withStyle(ChatFormatting.GOLD))
            .append(Component.literal(joining ? " is running " : " has started ").withStyle(ChatFormatting.GRAY))
            .append(openButton("[Open]", ChatFormatting.GREEN, false));
    }

    private static List<String> rewardLines(EventType type, Config config, Predicate<String> installed) {
        if (type.mode() == EventType.Mode.RANKING) {
            return EventText.prizes(config, installed);
        }
        String reward = EventText.reward(config.goalReward(type), installed);
        return reward.isEmpty() ? List.of() : List.of(winners(type) + " wins " + reward + ".");
    }

    static MutableComponent results(Round round, Config config, Predicate<String> installed) {
        MutableComponent results = prefix()
            .append(Component.literal(displayName(round.type()) + " is over!").withStyle(ChatFormatting.GOLD))
            .append(Component.literal(" " + outcome(round)).withStyle(ChatFormatting.GRAY));
        for (Round.Entry entry : podium(round)) {
            results.append(Component.literal("\n #" + round.rank(entry.id()) + " ").withStyle(ChatFormatting.YELLOW))
                .append(Component.literal(entry.name()).withStyle(ChatFormatting.WHITE))
                .append(Component.literal(" - " + points(entry.points())).withStyle(ChatFormatting.GRAY));
            if (round.type().mode() == EventType.Mode.RANKING) {
                String prize = EventText.reward(Rewards.earned(config, round, entry.id()), installed);
                if (!prize.isEmpty()) {
                    results.append(Component.literal(" - " + prize).withStyle(ChatFormatting.GREEN));
                }
            }
        }
        return results;
    }

    private static Component openButton(String label, ChatFormatting color, boolean underlined) {
        return Component.literal(label).withStyle(style -> style
            .withColor(color)
            .withUnderlined(underlined)
            .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/event"))
            .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                Component.literal("See the task, your progress and the reward"))));
    }

    // Older Better-UI versions look up this signature by name and cannot supply the prize table.
    static String instructions(Round round) {
        return instructions(round, round.type().mode() == EventType.Mode.RANKING
                ? "See /event status for this round's prizes." : winners(round.type()) + " wins the same reward.");
    }

    static String instructions(Round round, Config config, Predicate<String> installed) {
        return instructions(round, promise(round, config, installed));
    }

    private static String instructions(Round round, String prizes) {
        return assignment(round) + "\n" + EventText.how(round.type()) + " " + prizes;
    }

    /** What to do, with the list when there is one. */
    static String assignment(Round round) {
        return switch (round.type()) {
            case SCAVENGER_HUNT, PRECISION_CRAFT, VARIETY_MOB_BOUNTY -> EventText.task(round) + "\n"
                + round.targets().stream().map(Presentation::targetName).collect(Collectors.joining(", "));
            default -> EventText.task(round);
        };
    }

    static String promise(Round round, Config config, Predicate<String> installed) {
        if (round.type().mode() != EventType.Mode.RANKING) {
            return winners(round.type()) + " wins the same reward.";
        }
        Config.Table table = config.activeRewards();
        List<String> places = new ArrayList<>();
        for (int place = 1; place <= 3; place++) {
            if (!EventText.payable(table.place(place), installed).equals(Config.Reward.NONE)) {
                places.add(EventText.ordinal(place));
            }
        }
        String prizes = switch (places.size()) {
            case 0 -> "";
            case 1 -> "Prize for " + places.getFirst() + " place.";
            case 2 -> "Prizes for " + String.join(" and ", places) + ".";
            default -> "Prizes for 1st, 2nd and 3rd.";
        };
        if (!EventText.payable(table.participation(), installed).equals(Config.Reward.NONE)) {
            String participation = places.size() == 3 ? "Everyone else who scores gets a little something."
                    : "Scorers in 4th place or lower get a small reward.";
            return prizes.isEmpty() ? participation : prizes + " " + participation;
        }
        return prizes.isEmpty() ? "No prizes this round." : prizes;
    }

    private static String winners(EventType type) {
        return switch (type.mode()) {
            case ANSWER -> "Everyone who gets it right";
            case FINISH -> "Everyone who finishes the list";
            case RANKING -> throw new IllegalArgumentException(type + " has a prize for each place");
        };
    }

    static String feedbackText(Round round, UUID player, int points) {
        return switch (round.type().mode()) {
            case ANSWER -> "You got it! Reward when the round ends";
            case RANKING -> "+" + points(points) + "  " + EventText.standing(round, player);
            case FINISH -> "+" + points(points) + "  " + round.progress(player) + "/" + round.goal() + " "
                + EventText.goalUnit(round.type()) + (round.reached(player) ? "  Goal reached!" : "");
        };
    }

    static String outcome(Round round) {
        List<Round.Entry> scorers = scorers(round);
        if (scorers.isEmpty()) {
            return "Nobody scored this time.";
        }
        if (round.type().mode() == EventType.Mode.RANKING) {
            return players(scorers.size()) + " scored.";
        }
        long winners = scorers.stream().filter(entry -> round.reached(entry.id())).count();
        if (winners == 0) {
            return "Nobody reached the goal this time.";
        }
        return players(winners) + (round.type().flash() ? " got it right." : " reached the goal.");
    }

    private static String players(long count) {
        return count == 1 ? "1 player" : count + " players";
    }

    static String targetName(String id) {
        return id.equals(RoundContent.BREW_TARGET) ? "Potion of Healing II" : titleCase(id.substring(id.indexOf(':') + 1));
    }

    static String subtitle(String task) {
        return subtitle(task, "See chat for details");
    }

    private static String subtitle(String task, String tooLong) {
        return task.length() <= MAX_SUBTITLE ? task : tooLong;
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

    static boolean loaded(long joinedMillis, long nowMillis) {
        return nowMillis - joinedMillis >= JOIN_DELAY_MILLIS;
    }

    static OptionalInt cue(long remainingMillis, int lastCue) {
        long seconds = secondsLeft(remainingMillis);
        return seconds > 0 && seconds < lastCue ? OptionalInt.of((int) seconds) : OptionalInt.empty();
    }

    private void display(ServerPlayer player, String phase) {
        boolean drawn = showHud(player, phase);
        if (wantsPopup(player)) {
            if (!drawn) {
                String headline = EventText.headline(round);
                String line = wantsChat(player) ? subtitle(headline) : subtitle(headline, "Use /event for details");
                title(player,
                    Component.literal(displayName(round.type())).withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD),
                    Component.literal(line).withStyle(ChatFormatting.YELLOW), 10, 60, 20);
            }
            player.playNotifySound(SoundEvents.NOTE_BLOCK_BELL.value(), SoundSource.MASTER, 0.7F, 1.2F);
        }
        showBar(player, drawn);
    }

    private void refresh(ServerPlayer player) {
        showBar(player, showHud(player, UPDATE));
    }

    /** For a change between two ticks, so the client does not get the time left of the last tick. */
    private void refreshNow(ServerPlayer player) {
        if (round != null) {
            now = Math.max(now, System.currentTimeMillis());
            refresh(player);
        }
    }

    private void showBar(ServerPlayer player, boolean drawnByHud) {
        if (drawnByHud) {
            removeBar(player);
        } else {
            refreshBar(player);
        }
    }

    /** Whether the client draws the event, so the vanilla bar and titles must stay away. */
    private boolean showHud(ServerPlayer player, String phase) {
        boolean bar = wantsBar(player);
        boolean popup = wantsPopup(player);
        if (!bar && !popup || !hud.canShow(player)) {
            clearHud(player);
            return false;
        }
        boolean fireworks = wantsFireworks(player);
        // The fixed time leaves only what the client cannot count down itself.
        String state = hudJson(player, round.startMillis(), UPDATE, bar, popup, fireworks);
        Shown shown = huds.get(player.getUUID());
        if (phase.equals(UPDATE) && shown != null && shown.player() == player && shown.state().equals(state)) {
            return true;
        }
        if (!hud.show(player, hudJson(player, now, phase, bar, popup, fireworks))) {
            clearHud(player);
            return false;
        }
        huds.put(player.getUUID(), new Shown(player, state));
        return true;
    }

    private String hudJson(ServerPlayer player, long nowMillis, String phase, boolean bar, boolean popup,
                           boolean fireworks) {
        return EventHudPayload.json(round, config, player.getUUID(), nowMillis, phase, bar, popup, fireworks,
            ModList.get()::isLoaded);
    }

    private void clearHud(ServerPlayer player) {
        if (huds.remove(player.getUUID()) != null) {
            hud.show(player, CLEAR_JSON);
        }
    }

    // The pop-up alone is gone in seconds and has only a short task, so without the bar chat tells everything.
    private boolean hasHudBar(ServerPlayer player) {
        return wantsBar(player) && hud.canShow(player);
    }

    /** Shows, updates or takes away the bar, whichever the player wants now. */
    private void refreshBar(ServerPlayer player) {
        if (wantsBar(player)) {
            updateBar(player);
        } else {
            removeBar(player);
        }
    }

    private void removeBar(ServerPlayer player) {
        Bar bar = bars.remove(player.getUUID());
        if (bar != null) {
            bar.remove();
        }
    }

    private void updateBar(ServerPlayer player) {
        Component name = Component.literal(EventText.bar(round, player.getUUID(), now));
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
        if (second <= TITLE_CUE_SECONDS && !huds.containsKey(player.getUUID())) {
            title(player, Component.literal(Integer.toString(second)).withStyle(ChatFormatting.RED),
                Component.empty(), 0, 15, 5);
        }
    }

    private static MutableComponent prefix() {
        return Component.literal("[Events] ").withStyle(ChatFormatting.AQUA);
    }

    private static MutableComponent iconPrefix(EventType type) {
        String icon = "{count:1,id:\"" + EventHudPayload.icon(type) + "\"}";
        return Component.empty().append(prefix().withStyle(style -> style.withInsertion(ICON_INSTEAD + icon)));
    }

    private static void title(ServerPlayer player, Component title, Component subtitle, int in, int stay, int out) {
        player.connection.send(new ClientboundSetTitlesAnimationPacket(in, stay, out));
        player.connection.send(new ClientboundSetSubtitleTextPacket(subtitle));
        player.connection.send(new ClientboundSetTitleTextPacket(title));
    }

    private void celebrate(ServerPlayer winner) {
        if (winner.isSpectator() || winner.isInvisible()) {
            return;
        }
        if (wantsFireworks(winner)) {
            winner.playNotifySound(SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.MASTER, 0.7F, 1.0F);
        }
        burst(winner, 0.0, 6.0, 0.0, FireworkExplosion.Shape.LARGE_BALL, IntList.of(0xFFD700, 0xFFA500));
        burst(winner, 3.0, 5.0, 2.0, FireworkExplosion.Shape.STAR, IntList.of(0x55FFFF, 0xFFFFFF));
        burst(winner, -3.0, 5.0, -2.0, FireworkExplosion.Shape.BURST, IntList.of(0xFF55FF, 0x55FF55));
    }

    // Packets only: a rocket that exists on the server would damage everything near it.
    private void burst(ServerPlayer winner, double dx, double dy, double dz,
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
            if (viewer.distanceToSqr(rocket) <= FIREWORK_RANGE * FIREWORK_RANGE && wantsFireworks(viewer)) {
                viewer.connection.send(packet);
            }
        }
    }
}
