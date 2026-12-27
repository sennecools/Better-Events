package com.betterevents;

import com.betterevents.PendingRewards.Debt;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PendingRewardsTest {
    private static final UUID ALEX = new UUID(0, 1);
    private static final UUID SAM = new UUID(0, 2);
    private static final String DIAMOND = "minecraft:diamond";
    private static final String APPLE = "minecraft:apple";

    @TempDir
    private Path folder;
    private Path file;
    private final FakeCashier cashier = new FakeCashier();

    @BeforeEach
    void locate() {
        file = folder.resolve("data/betterevents/pending-rewards.json");
    }

    private static Debt debt(UUID player, long coins, long xp, Map<String, Integer> items) {
        return new Debt(player, "trivia", coins, xp, false, items);
    }

    private PendingRewards restart() {
        return PendingRewards.load(file);
    }

    private PendingRewards owing(String key, Debt debt) {
        PendingRewards pending = restart();
        pending.add(Map.of(key, debt));
        return pending;
    }

    @Test
    void anOfflineRewardSurvivesARestartAndArrivesOnce() {
        owing("round:alex", debt(ALEX, 50, 20, Map.of(DIAMOND, 3))).settleAll(cashier);
        assertEquals(50, cashier.coins(ALEX));
        assertEquals(0, cashier.xp(ALEX));
        assertEquals(Map.of(), cashier.items(ALEX));

        PendingRewards pending = restart();
        cashier.online.add(ALEX);
        pending.settle(ALEX, cashier);
        pending.settle(ALEX, cashier);
        restart().settle(ALEX, cashier);

        assertEquals(50, cashier.coins(ALEX));
        assertEquals(20, cashier.xp(ALEX));
        assertEquals(Map.of(DIAMOND, 3), cashier.items(ALEX));
        assertTrue(restart().debts().isEmpty());
    }

    @Test
    void anOnlinePlayerIsPaidAtOnceAndNothingStaysPending() {
        cashier.online.add(ALEX);
        owing("round:alex", debt(ALEX, 50, 20, Map.of(DIAMOND, 3))).settleAll(cashier);

        assertEquals(20, cashier.xp(ALEX));
        assertEquals(Map.of(DIAMOND, 3), cashier.items(ALEX));
        assertTrue(restart().debts().isEmpty());
    }

    @Test
    void anEventEndedByTheServerStopIsPaidOnceAfterTheRestart() {
        cashier.online.add(ALEX);
        cashier.open = false;
        Debt alex = debt(ALEX, 50, 20, Map.of(DIAMOND, 3));
        Debt sam = debt(SAM, 50, 20, Map.of(DIAMOND, 3));
        PendingRewards stopping = restart();
        stopping.add(Map.of("round:alex", alex, "round:sam", sam));
        stopping.settleAll(cashier);
        stopping.settle(ALEX, cashier);

        assertEquals(List.of(), cashier.deposits);
        assertEquals(0, cashier.xpRequests);
        assertEquals(Map.of(), cashier.items(ALEX));
        assertEquals(Map.of("round:alex", alex, "round:sam", sam), restart().debts());

        cashier.open = true;
        PendingRewards started = restart();
        for (UUID player : List.of(ALEX, SAM, ALEX)) {
            cashier.online.add(player);
            started.settle(player, cashier);
        }
        for (UUID player : List.of(ALEX, SAM)) {
            assertEquals(50, cashier.coins(player));
            assertEquals(20, cashier.xp(player));
            assertEquals(Map.of(DIAMOND, 3), cashier.items(player));
        }
        assertTrue(restart().debts().isEmpty());
    }

    @Test
    void oneBrokenItemDoesNotBlockOtherRewardsOrLaterDebtsForTheSamePlayer() {
        cashier.online.addAll(List.of(ALEX, SAM));
        cashier.brokenItem = DIAMOND;
        PendingRewards pending = owing("first", debt(ALEX, 0, 0, Map.of(DIAMOND, 1)));
        pending.add(Map.of("second", debt(SAM, 0, 0, Map.of(APPLE, 2))));
        pending.settleAll(cashier);
        assertEquals(Map.of(APPLE, 2), cashier.items(SAM));

        pending.add(Map.of("third", debt(ALEX, 0, 0, Map.of(APPLE, 3))));
        pending.settle(ALEX, cashier);
        assertEquals(Map.of(APPLE, 3), cashier.items(ALEX));
        assertEquals(Set.of("first"), restart().debts().keySet());
        cashier.brokenItem = null;
        pending.settleAll(cashier);
        assertEquals(Map.of(APPLE, 3, DIAMOND, 1), cashier.items(ALEX));
        assertTrue(restart().debts().isEmpty());
    }

    @Test
    void whatDoesNotFitStaysPendingUntilThereIsRoom() {
        cashier.online.add(ALEX);
        cashier.room = 2;
        PendingRewards pending = owing("round:alex", debt(ALEX, 0, 20, Map.of(DIAMOND, 3)));
        pending.settleAll(cashier);
        pending.settle(ALEX, cashier);

        assertEquals(Map.of(DIAMOND, 2), cashier.items(ALEX));
        assertEquals(Map.of("round:alex", debt(ALEX, 0, 0, Map.of(DIAMOND, 1))), restart().debts());

        cashier.room = 64;
        restart().settle(ALEX, cashier);
        restart().settle(ALEX, cashier);

        assertEquals(Map.of(DIAMOND, 3), cashier.items(ALEX));
        assertEquals(20, cashier.xp(ALEX));
        assertTrue(restart().debts().isEmpty());
    }

    @Test
    void reconnectingDuringADelayedDepositDoesNotRequestItAgain() {
        cashier.hold = true;
        PendingRewards pending = owing("round:alex", debt(ALEX, 50, 0, Map.of()));
        pending.settleAll(cashier);
        cashier.online.add(ALEX);
        pending.settle(ALEX, cashier);
        assertEquals(List.of("round:alex"), cashier.deposits);

        cashier.release();
        pending.settle(ALEX, cashier);
        assertEquals(List.of("round:alex"), cashier.deposits);
        assertEquals(50, cashier.coins(ALEX));
        assertTrue(restart().debts().isEmpty());
    }

    @Test
    void aDepositWithoutAnAnswerIsRepeatedWithTheSameKeyAfterARestart() {
        cashier.hold = true;
        owing("round:alex", debt(ALEX, 50, 0, Map.of())).settleAll(cashier);
        assertEquals(50, cashier.coins(ALEX));

        cashier.hold = false;
        restart().settle(ALEX, cashier);

        assertEquals(List.of("round:alex", "round:alex"), cashier.deposits);
        assertEquals(50, cashier.coins(ALEX));
        assertTrue(restart().debts().isEmpty());
    }

    @Test
    void anAnswerDuringTheShutdownIsSaved() throws InterruptedException {
        cashier.hold = true;
        cashier.online.add(ALEX);
        owing("round:alex", debt(ALEX, 50, 20, Map.of())).settleAll(cashier);
        Thread database = new Thread(cashier::release);
        database.start();
        database.join();

        assertTrue(restart().debts().isEmpty());
    }

    @Test
    void aRefusedPaymentStaysPendingAndIsTriedAgain() {
        cashier.online.add(ALEX);
        cashier.refuse = true;
        Debt debt = debt(ALEX, 50, 20, Map.of());
        owing("round:alex", debt).settleAll(cashier);
        assertEquals(Map.of("round:alex", debt), restart().debts());

        cashier.refuse = false;
        restart().settle(ALEX, cashier);
        assertEquals(50, cashier.coins(ALEX));
        assertEquals(20, cashier.xp(ALEX));
        assertTrue(restart().debts().isEmpty());
    }

    @Test
    void xpIsMarkedOnDiskBeforeItIsRequestedAndNeverRequestedTwice() {
        cashier.online.add(ALEX);
        cashier.hold = true;
        cashier.beforeXp = () -> assertTrue(saved().contains("\"xpSent\": true"));
        PendingRewards pending = owing("round:alex", debt(ALEX, 0, 20, Map.of()));
        pending.settleAll(cashier);
        pending.settle(ALEX, cashier);
        assertEquals(1, cashier.xpRequests);

        restart().settle(ALEX, cashier);
        assertEquals(1, cashier.xpRequests);
        assertTrue(restart().debts().isEmpty());
    }

    @Test
    void anUnknownXpAnswerDoesNotCostTheOtherParts() {
        cashier.online.add(ALEX);
        cashier.hold = true;
        cashier.room = 0;
        owing("round:alex", debt(ALEX, 50, 20, Map.of(APPLE, 4))).settleAll(cashier);

        assertEquals(Map.of("round:alex", debt(ALEX, 50, 0, Map.of(APPLE, 4))), restart().debts());
    }

    @Test
    void severalEventsAddUpAndPlayersStayApart() {
        PendingRewards pending = restart();
        pending.add(Map.of("one:alex", debt(ALEX, 0, 1, Map.of(DIAMOND, 1)), "one:sam", debt(SAM, 0, 5, Map.of(APPLE, 5))));
        pending.add(Map.of("two:alex", debt(ALEX, 0, 2, Map.of(DIAMOND, 2))));
        cashier.online.add(ALEX);
        cashier.online.add(SAM);
        pending.settle(ALEX, cashier);

        assertEquals(3, cashier.xp(ALEX));
        assertEquals(Map.of(DIAMOND, 3), cashier.items(ALEX));
        assertEquals(0, cashier.xp(SAM));
        assertEquals(Set.of("one:sam"), restart().debts().keySet());
    }

    @Test
    void recordingTheSameEventAgainDoesNotAddToAPendingReward() {
        PendingRewards pending = owing("round:alex", debt(ALEX, 0, 20, Map.of(DIAMOND, 3)));
        pending.add(Map.of("round:alex", debt(ALEX, 0, 20, Map.of(DIAMOND, 3))));
        cashier.online.add(ALEX);
        pending.settle(ALEX, cashier);

        assertEquals(20, cashier.xp(ALEX));
        assertEquals(Map.of(DIAMOND, 3), cashier.items(ALEX));
    }

    @Test
    void rewardsSavedByAnEarlierVersionArePaidOnceAndTheFileFormatIsUnchanged() throws IOException {
        String alexKey = "betterevents:1766790000000:fishing_derby:00000000-0000-0000-0000-000000000001";
        String samKey = "betterevents:1766797200000:trivia:00000000-0000-0000-0000-000000000002";
        String version120 = """
                {
                  "betterevents:1766790000000:fishing_derby:00000000-0000-0000-0000-000000000001": {
                    "player": "00000000-0000-0000-0000-000000000001",
                    "event": "fishing_derby",
                    "coins": 50,
                    "xp": 50,
                    "xpSent": false,
                    "items": {
                      "minecraft:diamond": 2,
                      "minecraft:apple": 8
                    }
                  },
                  "betterevents:1766797200000:trivia:00000000-0000-0000-0000-000000000002": {
                    "player": "00000000-0000-0000-0000-000000000002",
                    "event": "trivia",
                    "coins": 0,
                    "xp": 100,
                    "xpSent": false,
                    "items": {
                      "minecraft:diamond": 1
                    }
                  }
                }
                """;
        Files.createDirectories(file.getParent());
        Files.writeString(file, version120);

        PendingRewards pending = restart();
        assertEquals(Map.of(
                alexKey, new Debt(ALEX, "fishing_derby", 50, 50, false, Map.of(DIAMOND, 2, APPLE, 8)),
                samKey, new Debt(SAM, "trivia", 0, 100, false, Map.of(DIAMOND, 1))), pending.debts());
        pending.add(Map.of());
        assertEquals(version120, saved());

        cashier.online.addAll(List.of(ALEX, SAM));
        pending.settleAll(cashier);
        pending.settleAll(cashier);
        restart().settleAll(cashier);

        assertEquals(List.of(alexKey), cashier.deposits);
        assertEquals(50, cashier.coins(ALEX));
        assertEquals(50, cashier.xp(ALEX));
        assertEquals(Map.of(DIAMOND, 2, APPLE, 8), cashier.items(ALEX));
        assertEquals(0, cashier.coins(SAM));
        assertEquals(100, cashier.xp(SAM));
        assertEquals(Map.of(DIAMOND, 1), cashier.items(SAM));
        assertTrue(restart().debts().isEmpty());
    }

    @Test
    void anUnreadableFileIsKeptAsideAndNewRewardsStillWork() throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, "{\"round:alex\": {\"player\"");

        owing("round:sam", debt(SAM, 0, 5, Map.of()));

        assertEquals(Set.of("round:sam"), restart().debts().keySet());
        try (var files = Files.list(file.getParent())) {
            assertEquals(1, files.filter(path -> path.getFileName().toString().contains(".unreadable-")).count());
        }
    }

    @Test
    void aFileThatCannotBeWrittenDoesNotStopThePayment() throws IOException {
        Files.createDirectories(file.resolveSibling(file.getFileName() + ".tmp"));
        cashier.online.add(ALEX);

        owing("round:alex", debt(ALEX, 50, 20, Map.of(DIAMOND, 3))).settleAll(cashier);

        assertEquals(50, cashier.coins(ALEX));
        assertEquals(Map.of(DIAMOND, 3), cashier.items(ALEX));
        assertFalse(Files.exists(file));
    }

    private String saved() {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    /** Keeps what was handed out across restarts and, like SimpleEconomy, commits each coin key once. */
    private static final class FakeCashier implements PendingRewards.Cashier {
        private final Set<UUID> online = new HashSet<>();
        private final List<String> deposits = new ArrayList<>();
        private final Map<String, Long> committed = new HashMap<>();
        private final Map<UUID, Long> coins = new HashMap<>();
        private final Map<UUID, Long> xp = new HashMap<>();
        private final Map<UUID, Map<String, Integer>> items = new HashMap<>();
        private final List<CompletableFuture<Void>> held = new ArrayList<>();
        private Runnable beforeXp = () -> {
        };
        private boolean open = true;
        private boolean hold;
        private boolean refuse;
        private int room = 64;
        private String brokenItem;
        private int xpRequests;

        private long coins(UUID player) {
            return coins.getOrDefault(player, 0L);
        }

        private long xp(UUID player) {
            return xp.getOrDefault(player, 0L);
        }

        private Map<String, Integer> items(UUID player) {
            return items.getOrDefault(player, Map.of());
        }

        private void release() {
            held.forEach(answer -> answer.complete(null));
        }

        private CompletableFuture<?> answer() {
            CompletableFuture<Void> answer = new CompletableFuture<>();
            if (hold) {
                held.add(answer);
            } else {
                answer.complete(null);
            }
            return answer;
        }

        @Override
        public boolean open() {
            return open;
        }

        @Override
        public boolean online(UUID player) {
            return online.contains(player);
        }

        @Override
        public CompletableFuture<?> payCoins(UUID player, long amount, String event, String key) {
            deposits.add(key);
            if (refuse) {
                return CompletableFuture.failedFuture(new IllegalStateException("BUSY"));
            }
            if (committed.putIfAbsent(key, amount) == null) {
                coins.merge(player, amount, Long::sum);
            }
            return answer();
        }

        @Override
        public CompletableFuture<?> payXp(UUID player, long amount) {
            beforeXp.run();
            xpRequests++;
            if (refuse) {
                return CompletableFuture.failedFuture(new IllegalStateException("BUSY"));
            }
            xp.merge(player, amount, Long::sum);
            return answer();
        }

        @Override
        public Map<String, Integer> giveItems(UUID player, Map<String, Integer> owed) {
            if (brokenItem != null && owed.containsKey(brokenItem)) {
                throw new IllegalStateException("Item unavailable");
            }
            Map<String, Integer> left = new LinkedHashMap<>();
            owed.forEach((id, count) -> {
                int given = Math.min(room, count);
                room -= given;
                if (given > 0) {
                    items.computeIfAbsent(player, unused -> new HashMap<>()).merge(id, given, Integer::sum);
                }
                if (given < count) {
                    left.put(id, count - given);
                }
            });
            return left;
        }
    }
}
