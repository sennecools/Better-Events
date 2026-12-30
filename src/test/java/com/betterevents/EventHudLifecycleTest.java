package com.betterevents;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundBossEventPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedPlayerList;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.PlayerList;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.neoforged.fml.ModList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

public class EventHudLifecycleTest {
    private static final UUID ALEX = new UUID(0, 1);

    /** Stands in for com.senne.betterui.Notices. */
    public static final class Settings {
        static final Map<String, Boolean> CHOICES = new HashMap<>();

        public static boolean wants(ServerPlayer player, String kind, boolean fallback) {
            return CHOICES.getOrDefault(kind, fallback);
        }

        public static void set(ServerPlayer player, String kind, boolean on) {
            CHOICES.put(kind, on);
        }
    }

    private static final class FakeHud implements Presentation.Hud {
        boolean supported = true;
        boolean delivers = true;
        final List<JsonObject> sent = new ArrayList<>();

        @Override
        public boolean canShow(ServerPlayer player) {
            return supported;
        }

        @Override
        public boolean show(ServerPlayer player, String json) {
            if (delivers) {
                sent.add(JsonParser.parseString(json).getAsJsonObject());
            }
            return delivers;
        }

        List<String> phases() {
            return sent.stream().map(data -> data.get("phase").getAsString()).toList();
        }

        JsonObject last() {
            return sent.getLast();
        }
    }

    private static final class Connection extends ServerGamePacketListenerImpl {
        List<Packet<?>> packets;

        private Connection() {
            super(null, null, null, null);
        }

        @Override
        public void send(Packet<?> packet) {
            packets.add(packet);
        }
    }

    private static final class Player extends ServerPlayer {
        UUID id;
        List<String> chat;

        private Player() {
            super(null, null, (GameProfile) null, null);
        }

        @Override
        public UUID getUUID() {
            return id;
        }

        @Override
        public void sendSystemMessage(Component message) {
            chat.add(message.getString());
        }

        @Override
        public void sendSystemMessage(Component message, boolean overlay) {
            chat.add(message.getString());
        }

        @Override
        public void displayClientMessage(Component message, boolean overlay) {
        }

        @Override
        public void playNotifySound(SoundEvent sound, SoundSource source, float volume, float pitch) {
        }

        long count(Class<?> type) {
            return ((Connection) connection).packets.stream().filter(type::isInstance).count();
        }
    }

    private final List<ServerPlayer> online = new CopyOnWriteArrayList<>();
    private final Map<UUID, ServerPlayer> byId = new HashMap<>();
    private final FakeHud hud = new FakeHud();
    private MinecraftServer server;
    private Presentation presentation;
    private Round round;
    private long start;

    @BeforeEach
    void setUp() throws Exception {
        Settings.CHOICES.clear();
        server = allocate(DedicatedServer.class);
        DedicatedPlayerList list = allocate(DedicatedPlayerList.class);
        set(PlayerList.class, list, "server", server);
        set(PlayerList.class, list, "players", online);
        set(PlayerList.class, list, "playersView", online);
        set(PlayerList.class, list, "playersByUUID", byId);
        set(MinecraftServer.class, server, "playerList", list);
        presentation = new Presentation(server, new NoticePreferences(Settings.class.getName()), hud);
        start = System.currentTimeMillis();
        round = new Round(EventType.APRICORN_HARVEST, "allthemons", start, start + 600_000, new Random(1));
    }

    private static <T> T allocate(Class<T> type) throws Exception {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return type.cast(((Unsafe) field.get(null)).allocateInstance(type));
    }

    private static void set(Class<?> owner, Object target, String name, Object value) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private Player login(UUID id) throws Exception {
        Player player = allocate(Player.class);
        player.id = id;
        player.chat = new ArrayList<>();
        Connection connection = allocate(Connection.class);
        connection.packets = new ArrayList<>();
        player.connection = connection;
        online.removeIf(other -> other.getUUID().equals(id));
        online.add(player);
        byId.put(id, player);
        return player;
    }

    private int bars() throws Exception {
        Field field = Presentation.class.getDeclaredField("bars");
        field.setAccessible(true);
        return ((Map<?, ?>) field.get(presentation)).size();
    }

    private void startEvent() {
        presentation.start(round, Config.defaults());
    }

    private void tick(long offsetMillis) {
        presentation.tick(round, start + offsetMillis);
    }

    @Test
    void supportedClientGetsOnlyTheHud() throws Exception {
        Player alex = login(ALEX);
        startEvent();

        assertEquals(List.of("start"), hud.phases());
        assertEquals(0, bars());
        assertEquals(0, alex.count(ClientboundBossEventPacket.class));
        assertEquals(0, alex.count(ClientboundSetTitleTextPacket.class));
    }

    @Test
    void unsupportedClientGetsTheBossBarAndTitle() throws Exception {
        hud.supported = false;
        Player alex = login(ALEX);
        startEvent();

        assertTrue(hud.sent.isEmpty());
        assertEquals(1, bars());
        assertTrue(alex.count(ClientboundBossEventPacket.class) > 0);
        assertEquals(1, alex.count(ClientboundSetTitleTextPacket.class));
    }

    @Test
    void failedSendFallsBackAndASupportedClientTakesTheBarAwayAgain() throws Exception {
        hud.delivers = false;
        login(ALEX);
        startEvent();
        assertEquals(1, bars());

        hud.delivers = true;
        tick(1_000);
        assertEquals(List.of("update"), hud.phases());
        assertEquals(0, bars());
    }

    @Test
    void unchangedStateIsNotSentAgainButAScoreChangeIs() throws Exception {
        Player alex = login(ALEX);
        startEvent();
        tick(1_000);
        tick(2_000);
        assertEquals(List.of("start"), hud.phases());

        presentation.feedback(alex, round.harvest(ALEX, "Alex"));
        assertEquals(List.of("start", "update"), hud.phases());
        assertEquals(1, hud.last().get("score").getAsInt());
        assertEquals(1, hud.last().get("place").getAsInt());
    }

    @Test
    void settingsAreSentAndTurningBothOffClearsOnce() throws Exception {
        Player alex = login(ALEX);
        startEvent();

        Settings.CHOICES.put(NoticePreferences.BAR, false);
        Settings.CHOICES.put(NoticePreferences.FIREWORKS, false);
        tick(1_000);
        assertFalse(hud.last().get("bar").getAsBoolean());
        assertTrue(hud.last().get("popup").getAsBoolean());
        assertFalse(hud.last().get("fireworks").getAsBoolean());

        presentation.hide(ALEX);
        tick(2_000);
        assertEquals(List.of("start", "update", "clear"), hud.phases());
        assertEquals(0, bars());
        assertEquals(0, alex.count(ClientboundBossEventPacket.class));

        presentation.show(ALEX);
        assertEquals("update", hud.last().get("phase").getAsString());
        assertTrue(hud.last().get("bar").getAsBoolean());
        assertTrue(hud.last().get("popup").getAsBoolean());
    }

    @Test
    void popupWithoutTheBarKeepsTheQuestionInChat() throws Exception {
        Player alex = login(ALEX);
        round = new Round(EventType.TRIVIA, "allthemons", start, start + 90_000, new Random(1));
        Settings.CHOICES.put(NoticePreferences.BAR, false);
        startEvent();

        assertEquals(List.of("start"), hud.phases());
        assertTrue(hud.last().get("popup").getAsBoolean());
        assertFalse(hud.last().get("bar").getAsBoolean());
        assertEquals(List.of(Presentation.announcement(round, Config.defaults(), false, start, ModList.get()::isLoaded).getString()),
            alex.chat);
        assertTrue(alex.chat.getFirst().contains(Presentation.assignment(round)));
        assertTrue(alex.chat.getFirst().endsWith("[Open event]"));

        alex.chat.clear();
        Settings.CHOICES.put(NoticePreferences.BAR, true);
        startEvent();
        assertEquals(List.of(Presentation.startLine(round, false).getString()), alex.chat);
        assertTrue(alex.chat.getFirst().endsWith("[Open]"));
        assertFalse(alex.chat.getFirst().contains(Presentation.assignment(round)));
    }

    @Test
    void barSettingAppliesToTheVanillaFallback() throws Exception {
        hud.supported = false;
        login(ALEX);
        startEvent();
        assertEquals(1, bars());

        Settings.CHOICES.put(NoticePreferences.BAR, false);
        tick(1_000);
        assertEquals(0, bars());
    }

    @Test
    void rejoinBeforeTheNextTickGetsTheEventAgainAfterLoading() throws Exception {
        login(ALEX);
        startEvent();

        Player again = login(ALEX);
        presentation.joined(again);
        tick(0);
        assertEquals(List.of("start"), hud.phases());

        tick(5_000);
        assertEquals(List.of("start", "update"), hud.phases());
    }

    @Test
    void leavingForgetsThePlayer() throws Exception {
        login(ALEX);
        startEvent();
        online.clear();
        byId.clear();
        tick(1_000);

        login(ALEX);
        tick(2_000);
        assertEquals(List.of("start", "update"), hud.phases());
    }

    @Test
    void replacedPlayerObjectGetsTheEventAgain() throws Exception {
        login(ALEX);
        startEvent();
        login(ALEX);
        tick(1_000);

        assertEquals(List.of("start", "update"), hud.phases());
    }

    @Test
    void clearRemovesTheHudAndTheNextRoundStartsFresh() throws Exception {
        login(ALEX);
        startEvent();
        presentation.clear();
        presentation.clear();
        assertEquals(List.of("start", "clear"), hud.phases());

        startEvent();
        assertEquals(List.of("start", "clear", "start"), hud.phases());
    }

    @Test
    void clearRemovesTheFallbackBar() throws Exception {
        hud.supported = false;
        Player alex = login(ALEX);
        startEvent();
        long sent = alex.count(ClientboundBossEventPacket.class);
        presentation.clear();

        assertEquals(0, bars());
        assertEquals(sent + 1, alex.count(ClientboundBossEventPacket.class));
        assertTrue(hud.sent.isEmpty());
    }

    @Test
    void finishSendsTheResultAndHideAfterwardsClearsIt() throws Exception {
        login(ALEX);
        startEvent();
        presentation.finish(round, Config.defaults());
        assertEquals(List.of("start", "finish"), hud.phases());

        presentation.hide(ALEX);
        assertEquals(List.of("start", "finish", "clear"), hud.phases());
    }
}
