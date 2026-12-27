package com.betterevents;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.brigadier.CommandDispatcher;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.UUID;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.CommandEvent;
import net.neoforged.neoforge.event.ServerChatEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class GameplayTest {
    private static final UUID ALEX = new UUID(0, 1);
    private static final UUID STEVE = new UUID(0, 2);

    private final List<String> consumed = new ArrayList<>();

    @AfterEach
    void showChatAgain() {
        BetterEvents.publishChatFilter(AnswerFilter.NONE);
    }

    private static void hideWord(String word) {
        BetterEvents.publishChatFilter(new AnswerFilter(List.of(word), true));
    }

    private static boolean hidesCommand(String command) {
        return BetterEvents.hideChat(Gameplay.spokenText(command));
    }

    private static Round wordRound() {
        return new Round(EventType.WORD_SCRAMBLE, "vanilla", 1_000, 2_000, new Random(42));
    }

    private static String say(Round round, UUID player, String text) {
        return Gameplay.privateLine(round.filter(), text,
                () -> Controller.Submission.valueOf(round.answer(player, "Player", text).name()));
    }

    private static String scrambled(String word) {
        return word.substring(1) + word.charAt(0);
    }

    private Gameplay.Candidate stack(String label, String id, boolean held, boolean plain) {
        return new Gameplay.Candidate(id, held, plain, () -> consumed.add(label));
    }

    @Test
    void consumesOnlyScoringItems() {
        int points = Gameplay.submitEach(
                List.of(stack("dirt", "minecraft:dirt", true, true), stack("clock", "minecraft:clock", false, true)),
                id -> id.equals("minecraft:clock") ? 5 : 0);
        assertEquals(5, points);
        assertEquals(List.of("clock"), consumed);
    }

    @Test
    void takesOneOfEachItemAndPrefersTheHeldStack() {
        int points = Gameplay.submitEach(
                List.of(stack("stored", "minecraft:clock", false, true), stack("held", "minecraft:clock", true, true),
                        stack("compass", "minecraft:compass", false, true)),
                id -> 3);
        assertEquals(6, points);
        assertEquals(List.of("held", "compass"), consumed);
    }

    @Test
    void customisedItemsNeedToBeHeld() {
        assertEquals(0, Gameplay.submitEach(List.of(stack("named", "minecraft:clock", false, false)), id -> 1));
        assertTrue(consumed.isEmpty());
        assertEquals(1, Gameplay.submitEach(List.of(stack("named", "minecraft:clock", true, false)), id -> 1));
        assertEquals(List.of("named"), consumed);
    }

    @Test
    void customisedStackDoesNotHideAPlainOne() {
        int points = Gameplay.submitEach(
                List.of(stack("named", "minecraft:clock", false, false), stack("plain", "minecraft:clock", false, true)),
                id -> 1);
        assertEquals(1, points);
        assertEquals(List.of("plain"), consumed);
    }

    @Test
    void recognisesFishingTreasure() {
        assertTrue(Gameplay.isTreasure("minecraft:nautilus_shell", false));
        assertTrue(Gameplay.isTreasure("minecraft:bow", true));
        assertFalse(Gameplay.isTreasure("minecraft:fishing_rod", false));
        assertFalse(Gameplay.isTreasure("minecraft:cod", false));
    }

    @Test
    void chatAndCommandsAreCheckedBeforeOtherModsPassThemOn() throws NoSuchMethodException {
        assertEquals(EventPriority.HIGHEST, Gameplay.class.getMethod("onChat", ServerChatEvent.class)
                .getAnnotation(SubscribeEvent.class).priority());
        assertEquals(EventPriority.HIGHEST, Gameplay.class.getMethod("onCommand", CommandEvent.class)
                .getAnnotation(SubscribeEvent.class).priority());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "me mace", "g mace", "say mace", "nickname mace", "nick mace", "teammsg mace", "tm mace", "ftbteams msg mace",
            "msg Alex mace", "tell Alex mace", "w Alex mace", "msg @a mace", "msg \"Alex\" mace", "msg  Alex mace",
            "/me mace", "minecraft:me mace", "/minecraft:msg Alex mace", "me  mace", "me is it M.A.C.E?", "g m a c e", "say came",
            "ap-chatbox mace", "advancedperipherals chatbox mace", "/ap-chatbox is it mace?",
            "advancedperipherals:ap-chatbox mace", "/advancedperipherals:advancedperipherals chatbox came"})
    void hidesTheAnswerInEverySpeakingCommand(String command) {
        hideWord("mace");
        assertTrue(hidesCommand(command));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "home mace", "menu mace", "global mace", "gamemode mace", "sayings mace", "nicknames mace", "tmp mace",
            "message Alex mace", "warp mace", "ftbteams info mace", "ftbteams msgs mace", "event start mace",
            "msg mace hello", "tell mace hello", "w mace", "msg \"mace\" hello", "me", "g", "msg Alex", "mace", "",
            "me hello all", "say good morning", "msg Alex see you later",
            "ap-chatbox hello all", "advancedperipherals chatbox turn the lights on", "ap-chatbox", "ap-chatboxes mace",
            "chatbox mace", "advancedperipherals mace", "advancedperipherals chatboxes mace",
            "advancedperipherals forceload mace"})
    void leavesOtherCommandsRecipientsAndNormalTextAlone(String command) {
        hideWord("mace");
        assertFalse(hidesCommand(command));
    }

    @Test
    void speakingCommandsWorkAgainAfterTheRound() {
        hideWord("mace");
        assertTrue(hidesCommand("me mace"));
        BetterEvents.publishChatFilter(AnswerFilter.NONE);
        assertFalse(hidesCommand("me mace"));
    }

    @Test
    void theConsoleMaySayAnything() {
        hideWord("mace");
        CommandSourceStack console = new CommandSourceStack(CommandSource.NULL, Vec3.ZERO, Vec2.ZERO, null, 4, "Server",
                Component.literal("Server"), null, null);
        CommandEvent event = new CommandEvent(new CommandDispatcher<CommandSourceStack>().parse("say mace", console));

        new Gameplay().onCommand(event);

        assertFalse(event.isCanceled());
    }

    @Test
    void everyoneGetsTheRightLineAndARepeatIsHiddenToo() {
        Round round = wordRound();
        String word = round.solution();
        BetterEvents.publishChatFilter(round.filter());

        assertEquals(Gameplay.RIGHT, say(round, ALEX, word));
        assertEquals(Gameplay.ALREADY, say(round, ALEX, word.toUpperCase(Locale.ROOT)));
        assertEquals(Gameplay.RIGHT, say(round, STEVE, "the " + word + "!"));
        assertEquals(round.score(ALEX), round.score(STEVE));
        assertTrue(BetterEvents.hideChat(word));
    }

    @Test
    void theSameLettersCountAsAWrongTry() {
        Round round = wordRound();
        String guess = scrambled(round.solution());
        BetterEvents.publishChatFilter(round.filter());

        assertTrue(BetterEvents.hideChat(guess));
        assertEquals(Gameplay.WRONG, say(round, ALEX, guess));
        assertEquals(new Round.Attempt(Round.Verdict.WRONG, 1), round.lastAttempt(ALEX));
        assertEquals(0, round.score(ALEX));
    }

    @Test
    void aSentenceWithTheAnswerIsHiddenButIsNoTry() {
        Round round = wordRound();
        String sentence = "i think it is " + round.solution() + " guys";
        BetterEvents.publishChatFilter(round.filter());

        assertTrue(BetterEvents.hideChat(sentence));
        assertEquals(Gameplay.NOT_SENT, say(round, ALEX, sentence));
        assertNull(round.lastAttempt(ALEX));
    }

    @Test
    void anAnswerAfterTheEndIsHiddenAndSaysSo() {
        Round round = wordRound();

        assertEquals(Gameplay.CLOSED,
                Gameplay.privateLine(round.filter(), round.solution(), () -> Controller.Submission.CLOSED));
    }

    @Test
    void normalChatPassesDuringAQuiz() {
        hideWord("mace");
        for (String line : List.of("hello everyone", "is it a sword?", "macerator for sale", "gg")) {
            assertFalse(BetterEvents.hideChat(line), line);
        }
    }
}
