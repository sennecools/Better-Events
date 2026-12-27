package com.betterevents;

import com.betterevents.Config.Reward;
import com.betterevents.Config.Table;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.items.ItemStackHandler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RewardsTest {

    private static final Table TABLE = new Table(
            new Reward(25, 10, Map.of("minecraft:diamond", 1)),
            new Reward(50, 20, Map.of("minecraft:diamond", 3)),
            new Reward(1, 1, Map.of("minecraft:golden_carrot", 8)),
            new Reward(1000, 0, Map.of("minecraft:diamond", 2, "minecraft:apple", 4)),
            new Reward(500, 250, Map.of("minecraft:emerald", 5)),
            new Reward(300, 150, Map.of("minecraft:emerald", 3)),
            new Reward(150, 100, Map.of("minecraft:emerald", 1)));

    private static Config config(int communityGoal) {
        return new Config("shared", 120, 10, 90, 2, communityGoal, 17, "", Map.of("shared", TABLE));
    }

    private static Round round(EventType type) {
        return new Round(type, "shared", 1000, 2000, new Random(7));
    }

    private static UUID player(int id) {
        return new UUID(0, id);
    }

    private static void harvest(Round round, int id, int times) {
        for (int time = 0; time < times; time++) {
            round.harvest(player(id), "player" + id);
        }
    }

    private static void scoreOnce(Round round, int id) {
        UUID player = player(id);
        String name = "player" + id;
        switch (round.type()) {
            case TRIVIA, WORD_SCRAMBLE -> round.answer(player, name, round.solution());
            case SCAVENGER_HUNT -> round.submit(player, name, round.targets().getFirst());
            case PRECISION_CRAFT -> round.craft(player, name, round.targets().getFirst());
            case VARIETY_MOB_BOUNTY -> round.kill(player, name, round.targets().getFirst());
            case FISHING_DERBY -> round.fish(player, name, 0, 64, 0, 0, 0, false);
            case TYPE_CATCH_CONTEST ->
                    round.capture(player, name, "species", Set.of(round.targets().getFirst()), 0, false);
            case BATTLE_BLITZ -> round.battle(player, name, 50, 50);
            case APRICORN_HARVEST -> round.harvest(player, name);
        }
    }

    @ParameterizedTest
    @EnumSource(value = EventType.class, names = {"TRIVIA", "WORD_SCRAMBLE"})
    void everyRightAnswerPaysTheSameQuizReward(EventType quiz) {
        Round round = round(quiz);
        for (int id = 1; id <= 5; id++) {
            round.answer(player(id), "player" + id, round.solution());
        }
        round.answer(player(6), "player6", "certainly not the answer");

        Map<UUID, Reward> payouts = Rewards.payouts(config(0), round);

        assertEquals(5, payouts.size());
        assertEquals(Set.of(TABLE.quiz()), Set.copyOf(payouts.values()));
        assertFalse(payouts.containsKey(player(6)));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 5})
    void thePodiumGetsItsPrizesAndEveryOtherScorerTheTakePartReward(int players) {
        Round round = round(EventType.APRICORN_HARVEST);
        List<Reward> byPlace = List.of(TABLE.first(), TABLE.second(), TABLE.third(), TABLE.participation(),
                TABLE.participation());
        Map<UUID, Reward> expected = new HashMap<>();
        for (int id = players; id >= 1; id--) {
            harvest(round, id, 10 - id);
            expected.put(player(id), byPlace.get(id - 1));
        }

        assertEquals(expected, Rewards.payouts(config(0), round));
    }

    @Test
    void aTieAtThirdPlaceGoesToWhoGotThereFirst() {
        Round round = round(EventType.APRICORN_HARVEST);
        harvest(round, 1, 5);
        harvest(round, 2, 4);
        harvest(round, 3, 1);
        harvest(round, 4, 2);
        harvest(round, 3, 1);

        assertEquals(Map.of(player(1), TABLE.first(), player(2), TABLE.second(), player(4), TABLE.third(),
                player(3), TABLE.participation()), Rewards.payouts(config(0), round));
    }

    @Test
    void aRankingEventPaysNoCommunityBonus() {
        Round round = round(EventType.APRICORN_HARVEST);
        harvest(round, 1, 150);
        harvest(round, 2, 60);

        assertEquals(Map.of(player(1), TABLE.first(), player(2), TABLE.second()),
                Rewards.payouts(config(100), round));
    }

    @ParameterizedTest
    @EnumSource(EventType.class)
    void whatAPlayerEarnedIsWhatIsPaid(EventType type) {
        Round round = round(type);
        for (int id = 1; id <= 5; id++) {
            scoreOnce(round, id);
        }
        Reward takePartAndCommunity = new Reward(1001, 1, Map.of("minecraft:golden_carrot", 8, "minecraft:diamond", 2,
                "minecraft:apple", 4));
        Reward quizAndCommunity = new Reward(1025, 10, Map.of("minecraft:diamond", 3, "minecraft:apple", 4));
        List<Reward> expected = switch (type.mode()) {
            case RANKING -> List.of(TABLE.first(), TABLE.second(), TABLE.third(), TABLE.participation(),
                    TABLE.participation());
            case FINISH -> Collections.nCopies(5, takePartAndCommunity);
            case ANSWER -> Collections.nCopies(5, quizAndCommunity);
        };

        Map<UUID, Reward> payouts = Rewards.payouts(config(1), round);

        assertEquals(expected, List.copyOf(payouts.values()));
        payouts.forEach((player, paid) -> assertEquals(paid, Rewards.earned(config(1), round, player)));
        assertEquals(Reward.NONE, Rewards.earned(config(1), round, player(6)));
    }

    @Test
    void aFinishedListPaysTheFullReward() {
        Round round = round(EventType.SCAVENGER_HUNT);
        round.targets().forEach(item -> round.submit(player(1), "player1", item));
        round.submit(player(2), "player2", round.targets().getFirst());

        assertEquals(Map.of(player(1), TABLE.event(), player(2), TABLE.participation()),
                Rewards.payouts(config(0), round));
    }

    @Test
    void theCommunityBonusComesOnTopForEveryScorer() {
        Round round = round(EventType.SCAVENGER_HUNT);
        round.targets().forEach(item -> round.submit(player(1), "player1", item));
        scoreOnce(round, 2);

        assertEquals(Map.of(
                        player(1), new Reward(1050, 20, Map.of("minecraft:diamond", 5, "minecraft:apple", 4)),
                        player(2), new Reward(1001, 1, Map.of("minecraft:golden_carrot", 8, "minecraft:diamond", 2,
                                "minecraft:apple", 4))),
                Rewards.payouts(config(round.total()), round));
        assertEquals(TABLE.event(), Rewards.payouts(config(round.total() + 1), round).get(player(1)));
    }

    @ParameterizedTest
    @EnumSource(EventType.class)
    void nobodyScoringPaysNobody(EventType type) {
        assertTrue(Rewards.payouts(config(1), round(type)).isEmpty());
    }

    @Test
    void theDepositKeyIsUniquePerEventAndPlayer() {
        assertEquals("betterevents:1000:trivia:" + player(1), Rewards.depositKey(round(EventType.TRIVIA), player(1)));
    }

    @Test
    void itemsFillTheInventoryAndTheRestIsReturned() {
        ItemStackHandler inventory = new ItemStackHandler(2);
        inventory.setStackInSlot(0, new ItemStack(Items.DIAMOND, 60));

        assertEquals(Map.of("minecraft:diamond", 6), Rewards.insert(inventory, Map.of("minecraft:diamond", 74)));
        assertEquals(64, inventory.getStackInSlot(0).getCount());
        assertEquals(64, inventory.getStackInSlot(1).getCount());
        assertEquals(Map.of("minecraft:apple", 1), Rewards.insert(inventory, Map.of("minecraft:apple", 1)));
    }

    @Test
    void anItemThatIsNotRegisteredIsReturnedAndNotLost() {
        assertEquals(Map.of("removedmod:coin", 2),
                Rewards.insert(new ItemStackHandler(1), Map.of("removedmod:coin", 2, "minecraft:apple", 1)));
    }

    @Test
    void whatWasGivenIsTheOwedAmountWithoutTheRest() {
        assertEquals(Map.of("minecraft:diamond", 2), Rewards.minus(
                Map.of("minecraft:diamond", 3, "minecraft:apple", 4), Map.of("minecraft:diamond", 1, "minecraft:apple", 4)));
    }

    @Test
    void aCommandAnswersThroughItsColour() {
        CompletableFuture<Void> added = new CompletableFuture<>();
        CommandSourceStack source = new CommandSourceStack(new Rewards.CommandAnswer(added), Vec3.ZERO, Vec2.ZERO, null, 4,
                "test", Component.literal("test"), null, null);
        source.sendSuccess(() -> Component.literal("Added 20 XP"), true);
        assertTrue(added.isDone() && !added.isCompletedExceptionally());

        CompletableFuture<Void> refused = new CompletableFuture<>();
        source.withSource(new Rewards.CommandAnswer(refused)).sendFailure(Component.literal("Busy"));
        assertEquals("Busy", assertThrows(CompletionException.class, refused::join).getCause().getMessage());
    }

    @Test
    void communityGoalOfZeroIsDisabled() {
        assertFalse(Rewards.communityGoalMet(0, 500));
        assertFalse(Rewards.communityGoalMet(100, 99));
        assertTrue(Rewards.communityGoalMet(100, 100));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"1 coin|1", "$1|1", "0.1 coins|10", "0.01 coins|100", "$0.000001|1000000"})
    void readsTheCurrencyScale(String formatted, long scale) {
        assertEquals(scale, Rewards.Economy.scale(formatted));
    }

    @ParameterizedTest
    @ValueSource(strings = {"coins", "0.02 coins", "1 of 1"})
    void refusesAnUnreadableCurrencyScale(String formatted) {
        assertThrows(IllegalStateException.class, () -> Rewards.Economy.scale(formatted));
    }

    public enum Status { SUCCESS, BUSY }

    public record Result(Status status) {
    }

    public interface FakeApi {
        String format(long amount);

        CompletableFuture<Result> deposit(UUID player, long amount, String reason, String key);
    }

    private static Rewards.Economy economy(Status status, List<String> deposits) {
        return new Rewards.Economy(FakeApi.class, new FakeApi() {
            @Override
            public String format(long amount) {
                return "%d.%02d coins".formatted(amount / 100, amount % 100);
            }

            @Override
            public CompletableFuture<Result> deposit(UUID player, long amount, String reason, String key) {
                deposits.add(amount + " " + reason + " " + key);
                return CompletableFuture.completedFuture(new Result(status));
            }
        });
    }

    @Test
    void depositsWholeCoinsInMinorUnits() {
        List<String> deposits = new ArrayList<>();
        assertEquals("25.00 coins", economy(Status.SUCCESS, deposits).deposit(new UUID(0, 1), 25, "why", "key").join());
        assertEquals(List.of("2500 why key"), deposits);
    }

    @Test
    void aRejectedDepositIsAFailure() {
        CompletableFuture<String> paid = economy(Status.BUSY, new ArrayList<>()).deposit(new UUID(0, 1), 25, "why", "key");
        assertTrue(assertThrows(CompletionException.class, paid::join).getMessage().contains("BUSY"));
    }

    @Test
    void anIncompatibleApiIsAFailureNotACrash() {
        assertTrue(new Rewards.Economy(Object.class, new Object())
                .deposit(new UUID(0, 1), 25, "why", "key").isCompletedExceptionally());
    }
}
