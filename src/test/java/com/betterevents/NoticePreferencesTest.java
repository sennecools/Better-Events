package com.betterevents;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.CommandDispatcher;
import io.netty.channel.embedded.EmbeddedChannel;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundBossEventPacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.world.BossEvent;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Sends the notices of an event to real server players and looks at the packets that leave. */
class NoticePreferencesTest {
    private static final int LENGTH = 100_000;

    /** Stands in for com.senne.betterui.Notices, with its "Only the important ones" mode. */
    public static final class FakeNotices {
        private static final Map<String, Boolean> CHOSEN = new HashMap<>();
        private static final Set<String> EXCEPTIONS = new HashSet<>();
        private static final List<String> SAVED = new ArrayList<>();
        private static boolean quiet;

        private static String key(ServerPlayer player, String kind) {
            return player.getUUID() + " " + kind;
        }

        public static boolean wants(ServerPlayer player, String kind, boolean fallback) {
            return quiet ? EXCEPTIONS.contains(key(player, kind)) : CHOSEN.getOrDefault(key(player, kind), fallback);
        }

        public static void set(ServerPlayer player, String kind, boolean on) {
            SAVED.add(kind + " " + on);
            if (!quiet) {
                CHOSEN.put(key(player, kind), on);
            } else if (on) {
                EXCEPTIONS.add(key(player, kind));
            } else {
                EXCEPTIONS.remove(key(player, kind));
            }
        }
    }

    public static final class BrokenNotices {
        public static boolean wants(ServerPlayer player, String kind, boolean fallback) {
            throw new IllegalStateException("broken");
        }

        public static void set(ServerPlayer player, String kind, boolean on) {
            throw new IllegalStateException("broken");
        }
    }

    public static final class IncompleteNotices {
        public static boolean wants(ServerPlayer player, String kind, boolean fallback) {
            return false;
        }
    }

    @TempDir
    static Path serverDir;
    private static GameTestServer server;

    private EmbeddedChannel channel;
    private ServerPlayer player;
    private Presentation presentation;
    private Round round;

    @BeforeAll
    static void startServer() throws Exception {
        var access = LevelStorageSource.createDefault(serverDir.resolve("saves")).createAccess("world");
        // The server refuses to start without a test function; this one never runs because the server never ticks.
        TestFunction unused = new TestFunction("batch", "unused", "minecraft:unused", 1, 0L, true, helper -> { });
        server = GameTestServer.create(Thread.currentThread(), access, ServerPacksSource.createPackRepository(access),
            List.of(unused), BlockPos.ZERO);
        server.initServer();
    }

    @AfterAll
    static void stopServer() {
        if (server != null) {
            ServerLifecycleHooks.handleServerStopping(server);
            server.stopServer();
            ServerLifecycleHooks.handleServerStopped(server);
        }
        server = null;
    }

    @BeforeEach
    void setUp() {
        FakeNotices.CHOSEN.clear();
        FakeNotices.EXCEPTIONS.clear();
        FakeNotices.SAVED.clear();
        FakeNotices.quiet = false;
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), "Alex"), false);
        player = new ServerPlayer(server, server.overworld(), cookie.gameProfile(), cookie.clientInformation());
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        channel = new EmbeddedChannel(connection);
        server.getPlayerList().placeNewPlayer(connection, player, cookie);
        use(FakeNotices.class);
        play(EventType.APRICORN_HARVEST);
    }

    @AfterEach
    void removePlayer() {
        presentation.clear();
        server.getPlayerList().remove(player);
    }

    private void use(Class<?> api) {
        presentation = new Presentation(server, new NoticePreferences(api.getName()));
    }

    private void withoutBetterUi() {
        presentation = new Presentation(server, new NoticePreferences("com.senne.betterui.Missing"));
    }

    private void play(EventType type) {
        long start = System.currentTimeMillis();
        round = new Round(type, "allthemons", start, start + LENGTH, new Random(1));
    }

    private void choose(String kind, boolean on) {
        FakeNotices.CHOSEN.put(FakeNotices.key(player, kind), on);
    }

    private List<String> start() {
        received();
        presentation.start(round, Config.defaults());
        return received();
    }

    private List<String> tick(long afterMillis) {
        presentation.tick(round, round.startMillis() + afterMillis);
        return received();
    }

    private List<String> finish() {
        presentation.finish(round, Config.defaults());
        return received();
    }

    /** What arrived since the last call; changes of a bar that is already there are left out. */
    private List<String> received() {
        List<String> notices = new ArrayList<>();
        for (Object message = channel.readOutbound(); message != null; message = channel.readOutbound()) {
            switch (message) {
                case ClientboundSystemChatPacket line -> notices.add(line.overlay() ? "progress" : "chat");
                case ClientboundSetTitleTextPacket title -> notices.add("title");
                case ClientboundSoundPacket sound -> notices.add("sound");
                case ClientboundBundlePacket rocket -> notices.add("firework");
                case ClientboundBossEventPacket bar -> bar.dispatch(new ClientboundBossEventPacket.Handler() {
                    @Override
                    public void add(UUID id, Component name, float progress, BossEvent.BossBarColor color,
                                    BossEvent.BossBarOverlay overlay, boolean darken, boolean music, boolean fog) {
                        notices.add("bar on");
                    }

                    @Override
                    public void remove(UUID id) {
                        notices.add("bar off");
                    }
                });
                default -> {
                }
            }
        }
        return notices;
    }

    @Test
    void withoutAChoiceEverythingArrives() {
        assertEquals(List.of("chat", "title", "sound", "bar on"), start());
        assertEquals(List.of(), tick(1_000));
        assertEquals(List.of("sound", "title"), tick(LENGTH - 3_000));
        presentation.feedback(player, round.harvest(player.getUUID(), "Alex"));
        assertEquals(List.of("progress", "sound"), received());
        assertEquals(List.of("bar off", "chat", "chat", "sound", "firework", "firework", "firework"), finish());
    }

    @Test
    void everyKindIsOffered() {
        assertEquals(Map.of("event.popup", true, "event.bar", true, "event.chat", true, "event.progress", true,
            "event.fireworks", true), NoticePreferences.notices(player));
    }

    @Test
    void withoutThePopupOnlyTheBarCountsDown() {
        choose(NoticePreferences.POPUP, false);

        assertEquals(List.of("chat", "bar on"), start());
        assertEquals(List.of(), tick(LENGTH - 3_000));
    }

    @Test
    void theBarFollowsItsSwitchDuringAnEvent() {
        choose(NoticePreferences.BAR, false);
        assertEquals(List.of("chat", "title", "sound"), start());

        choose(NoticePreferences.BAR, true);
        assertEquals(List.of("bar on"), tick(1_000));
        choose(NoticePreferences.BAR, false);
        assertEquals(List.of("bar off"), tick(2_000));
        assertEquals(List.of("sound", "title"), tick(LENGTH - 3_000));
    }

    @Test
    void withoutChatAnEventStartsAndEndsInSilence() {
        choose(NoticePreferences.CHAT, false);

        assertEquals(List.of("title", "sound", "bar on"), start());
        assertEquals(List.of("bar off"), finish());
    }

    @Test
    void withoutChatAScorerStillReadsTheirOwnResult() {
        choose(NoticePreferences.CHAT, false);
        start();
        round.harvest(player.getUUID(), "Alex");
        received();
        presentation.finish(round, Config.defaults());
        assertEquals(List.of("[Events] " + EventText.ownResult(Config.defaults(), round, player.getUUID(),
            ModList.get()::isLoaded)), chatLines());
    }

    @Test
    void onlyARankingEventTellsPlayersTheirOwnResult() {
        choose(NoticePreferences.FIREWORKS, false);
        play(EventType.WORD_SCRAMBLE);
        start();
        round.answer(player.getUUID(), "Alex", round.solution());
        assertEquals(List.of("bar off", "chat"), finish());
    }

    private List<String> chatLines() {
        List<String> lines = new ArrayList<>();
        for (Object message = channel.readOutbound(); message != null; message = channel.readOutbound()) {
            if (message instanceof ClientboundSystemChatPacket line && !line.overlay()) {
                lines.add(line.content().getString());
            }
        }
        return lines;
    }

    @Test
    void someoneWhoJoinsGetsOnlyTheirOwnKinds() {
        choose(NoticePreferences.CHAT, false);
        presentation.joined(player);
        assertEquals(List.of(), start());
        assertEquals(List.of("title", "sound", "bar on"), tick(10_000));
    }

    @Test
    void aQuizAnswerIsConfirmedWithoutProgressLines() {
        choose(NoticePreferences.PROGRESS, false);
        start();
        presentation.feedback(player, 1);
        assertEquals(List.of(), received());

        play(EventType.WORD_SCRAMBLE);
        start();
        presentation.feedback(player, 10);
        assertEquals(List.of("progress", "sound"), received());
    }

    @Test
    void handedInItemsAreConfirmedOnceWithProgressLines() throws Exception {
        handInTwoItems(List.of("chat", "title", "sound", "bar on"));
    }

    @Test
    void handedInItemsAreConfirmedOnceWithoutProgressLines() throws Exception {
        choose(NoticePreferences.PROGRESS, false);
        handInTwoItems(List.of("chat", "title", "sound", "bar on"));
    }

    @Test
    void handedInItemsAreConfirmedOnceInQuietMode() throws Exception {
        FakeNotices.quiet = true;
        handInTwoItems(List.of());
    }

    private void handInTwoItems(List<String> announced) throws Exception {
        Controller controller = new Controller(server, Config.defaults());
        Field host = Controller.class.getDeclaredField("host");
        host.setAccessible(true);
        Field shown = host.get(controller).getClass().getDeclaredField("presentation");
        shown.setAccessible(true);
        shown.set(host.get(controller), presentation);
        CommandDispatcher<CommandSourceStack> commands = new CommandDispatcher<>();
        EventCommands.register(commands, () -> controller, serverDir);

        received();
        assertEquals(Controller.Start.STARTED, controller.start(EventType.SCAVENGER_HUNT));
        assertEquals(announced, received());
        List<Item> wanted = controller.current().targets().stream().limit(2)
            .map(id -> BuiltInRegistries.ITEM.get(ResourceLocation.parse(id))).toList();
        for (int slot = 0; slot < wanted.size(); slot++) {
            player.getInventory().setItem(slot, new ItemStack(wanted.get(slot), 2));
        }

        assertEquals(20, commands.execute("event submit", player.createCommandSourceStack()));
        assertEquals(List.of("progress", "sound"), received());
        assertEquals(List.of(1, 1), wanted.stream().map(player.getInventory()::countItem).toList());

        assertEquals(0, commands.execute("event submit", player.createCommandSourceStack()));
        assertEquals(List.of("chat"), received());
        assertEquals(List.of(1, 1), wanted.stream().map(player.getInventory()::countItem).toList());
    }

    @Test
    void withoutFireworksTheResultsStillArrive() {
        choose(NoticePreferences.FIREWORKS, false);
        start();
        round.harvest(player.getUUID(), "Alex");
        assertEquals(List.of("bar off", "chat", "chat"), finish());
    }

    @Test
    void hideAndShowSetBothKindsWhenTheyDiffer() {
        start();
        choose(NoticePreferences.POPUP, false);
        presentation.hide(player.getUUID());
        assertEquals(List.of("event.popup false", "event.bar false"), FakeNotices.SAVED);
        assertEquals(List.of("bar off"), received());

        FakeNotices.SAVED.clear();
        choose(NoticePreferences.POPUP, true);
        presentation.show(player.getUUID());
        assertEquals(List.of("event.popup true", "event.bar true"), FakeNotices.SAVED);
        assertEquals(List.of("bar on"), received());
    }

    @Test
    void showBringsBackOnlyTheDisplayInQuietMode() {
        choose(NoticePreferences.POPUP, false);
        Map<String, Boolean> earlier = Map.copyOf(FakeNotices.CHOSEN);
        FakeNotices.quiet = true;
        assertEquals(List.of(), start());

        presentation.show(player.getUUID());
        assertEquals(List.of("bar on"), received());
        assertEquals(List.of("sound", "title"), tick(LENGTH - 3_000));
        presentation.feedback(player, 1);
        assertEquals(List.of(), received());

        presentation.hide(player.getUUID());
        assertEquals(List.of("bar off"), received());
        assertEquals(List.of(), tick(LENGTH - 2_000));
        assertEquals(earlier, FakeNotices.CHOSEN);
    }

    @Test
    void withoutBetterUiHideWorksAsBefore() {
        withoutBetterUi();
        start();
        presentation.hide(player.getUUID());
        assertEquals(List.of("bar off"), received());
        assertEquals(List.of(), tick(LENGTH - 3_000));
        assertEquals(List.of("chat"), finish());

        play(EventType.APRICORN_HARVEST);
        assertEquals(List.of("chat"), start());
        presentation.show(player.getUUID());
        assertEquals(List.of("bar on"), received());
    }

    @Test
    void aFailingStoreHidesNothingAndHideDoesNotPretend() {
        use(BrokenNotices.class);

        assertEquals(List.of("chat", "title", "sound", "bar on"), start());
        assertThrows(IllegalStateException.class, () -> presentation.hide(player.getUUID()));
    }

    @Test
    void anIncompleteApiCountsAsMissing() {
        NoticePreferences preferences = new NoticePreferences(IncompleteNotices.class.getName());

        assertFalse(preferences.available());
        assertTrue(preferences.wants(player, NoticePreferences.BAR, true));
        assertFalse(preferences.wants(player, NoticePreferences.BAR, false));
    }

    @Test
    void olderBetterUiVersionsStillFindTheHiddenPlayers() throws ReflectiveOperationException {
        assertEquals(Controller.Host.class, Controller.class.getDeclaredField("host").getType());
        assertEquals(Presentation.class,
            Class.forName("com.betterevents.Controller$ServerHost").getDeclaredField("presentation").getType());
        assertEquals(Set.class, Presentation.class.getDeclaredField("hidden").getType());
    }
}
