package com.betterevents;

import com.betterevents.Config.Reward;
import com.betterevents.Config.Table;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RewardsTest {

    private static final Table TABLE = new Table(
            new Reward(100, 10, Map.of("minecraft:diamond", 3)),
            new Reward(50, 5, Map.of("minecraft:diamond", 2)),
            new Reward(25, 2, Map.of()),
            new Reward(1, 1, Map.of("minecraft:diamond", 1)),
            new Reward(1000, 0, Map.of("minecraft:apple", 4)));

    private static Round.Entry entry(int id, int points) {
        return new Round.Entry(new UUID(0, id), "player" + id, points);
    }

    @Test
    void onlyPlayersWithAPointScore() {
        assertEquals(List.of(entry(1, 5), entry(2, 1)), Rewards.scorers(List.of(entry(1, 5), entry(2, 1), entry(3, 0))));
    }

    @Test
    void topThreeGetTheirPlaceOnTopOfParticipation() {
        Map<UUID, Reward> payouts = Rewards.payouts(TABLE,
                List.of(entry(4, 9), entry(3, 7), entry(2, 7), entry(1, 1)), false);

        assertEquals(List.of(new UUID(0, 4), new UUID(0, 3), new UUID(0, 2), new UUID(0, 1)),
                List.copyOf(payouts.keySet()));
        assertEquals(new Reward(101, 11, Map.of("minecraft:diamond", 4)), payouts.get(new UUID(0, 4)));
        assertEquals(new Reward(51, 6, Map.of("minecraft:diamond", 3)), payouts.get(new UUID(0, 3)));
        assertEquals(new Reward(26, 3, Map.of("minecraft:diamond", 1)), payouts.get(new UUID(0, 2)));
        assertEquals(TABLE.participation(), payouts.get(new UUID(0, 1)));
    }

    @Test
    void communityBonusGoesToEveryScorer() {
        Map<UUID, Reward> payouts = Rewards.payouts(TABLE,
                List.of(entry(1, 4), entry(2, 3), entry(3, 2), entry(4, 1)), true);

        assertEquals(new Reward(1101, 11, Map.of("minecraft:diamond", 4, "minecraft:apple", 4)),
                payouts.get(new UUID(0, 1)));
        assertEquals(new Reward(1001, 1, Map.of("minecraft:diamond", 1, "minecraft:apple", 4)),
                payouts.get(new UUID(0, 4)));
    }

    @Test
    void nobodyScoringPaysNobody() {
        assertTrue(Rewards.payouts(TABLE, List.of(), true).isEmpty());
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
