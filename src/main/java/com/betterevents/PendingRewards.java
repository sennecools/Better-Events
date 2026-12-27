package com.betterevents;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.UnaryOperator;

/** Rewards that are not completely paid yet, kept on disk so that a disconnect or restart neither loses nor repeats them. */
final class PendingRewards {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final TypeToken<Map<String, Debt>> CONTENT = new TypeToken<>() {
    };

    private final Path file;
    private final Map<String, Debt> debts;
    private final Set<String> coinsInFlight = new HashSet<>();

    /** What a player still gets for one event; xpSent means the XP was requested and the outcome is not known. */
    record Debt(UUID player, String event, long coins, long xp, boolean xpSent, Map<String, Integer> items) {
        Debt {
            Objects.requireNonNull(player, "player");
            Objects.requireNonNull(event, "event");
            items = Collections.unmodifiableMap(new LinkedHashMap<>(items));
        }

        boolean settled() {
            return coins <= 0 && xp <= 0 && items.isEmpty();
        }

        private Debt withoutCoins() {
            return new Debt(player, event, 0, xp, xpSent, items);
        }

        private Debt withXp(long left, boolean sent) {
            return new Debt(player, event, coins, left, sent, items);
        }

        private Debt withItems(Map<String, Integer> left) {
            return new Debt(player, event, coins, xp, xpSent, left);
        }
    }

    /** Hands out the rewards. A future completes normally only when the payment is final. */
    interface Cashier {
        /** False while the server stops: the other mods close in any order, so everything waits for the next start. */
        boolean open();

        boolean online(UUID player);

        /** The same key never pays twice. */
        CompletableFuture<?> payCoins(UUID player, long coins, String event, String key);

        CompletableFuture<?> payXp(UUID player, long xp);

        /** Returns the items that could not be given. */
        Map<String, Integer> giveItems(UUID player, Map<String, Integer> items);
    }

    private PendingRewards(Path file, Map<String, Debt> debts) {
        this.file = file;
        this.debts = debts;
    }

    static PendingRewards load(Path file) {
        if (Files.notExists(file)) {
            return new PendingRewards(file, new LinkedHashMap<>());
        }
        try {
            PendingRewards pending = new PendingRewards(file, read(file));
            pending.closeUnknownXp();
            return pending;
        } catch (IOException | RuntimeException e) {
            Path aside = file.resolveSibling(file.getFileName() + ".unreadable-" + System.currentTimeMillis());
            LOGGER.error("Could not read the pending event rewards, they are not paid; moving the file to {}", aside, e);
            try {
                Files.move(file, aside);
            } catch (IOException move) {
                throw new UncheckedIOException("Could not move " + file, move);
            }
            return new PendingRewards(file, new LinkedHashMap<>());
        }
    }

    private static Map<String, Debt> read(Path file) throws IOException {
        Map<String, Debt> content = GSON.fromJson(Files.readString(file), CONTENT);
        if (content == null || content.containsValue(null)) {
            throw new JsonParseException("incomplete file");
        }
        return new LinkedHashMap<>(content);
    }

    // Better-Leveling has no idempotency key, so XP with an unknown outcome is reported instead of sent again.
    private void closeUnknownXp() {
        for (Map.Entry<String, Debt> entry : List.copyOf(debts.entrySet())) {
            Debt debt = entry.getValue();
            if (debt.xpSent()) {
                LOGGER.error("The server stopped while {} was getting {} event XP for {}; not sent again, check it by hand",
                        debt.player(), debt.xp(), entry.getKey());
                update(entry.getKey(), current -> current.withXp(0, false));
            }
        }
    }

    /** Records everything before the first payment; a key that is already pending is not added again. */
    synchronized void add(Map<String, Debt> owed) {
        owed.forEach(debts::putIfAbsent);
        save();
    }

    synchronized Map<String, Debt> debts() {
        return new LinkedHashMap<>(debts);
    }

    void settleAll(Cashier cashier) {
        debts().forEach((key, debt) -> settleSafely(key, debt, cashier));
    }

    void settle(UUID player, Cashier cashier) {
        debts().forEach((key, debt) -> {
            if (debt.player().equals(player)) {
                settleSafely(key, debt, cashier);
            }
        });
    }

    private void settleSafely(String key, Debt debt, Cashier cashier) {
        try {
            settle(key, debt, cashier);
        } catch (RuntimeException error) {
            LOGGER.error("Could not settle event reward {} for {}, keeping it pending", key, debt.player(), error);
        }
    }

    private void settle(String key, Debt debt, Cashier cashier) {
        if (!cashier.open()) {
            return;
        }
        if (debt.coins() > 0 && startCoins(key)) {
            cashier.payCoins(debt.player(), debt.coins(), debt.event(), key)
                    .whenComplete((paid, error) -> coinsAnswered(key, debt, error));
        }
        if (!cashier.online(debt.player())) {
            return;
        }
        boolean sendXp = debt.xp() > 0 && !debt.xpSent();
        Map<String, Integer> left = debt.items().isEmpty() ? debt.items() : cashier.giveItems(debt.player(), debt.items());
        if (sendXp || !left.equals(debt.items())) {
            update(key, current -> current.withItems(left).withXp(current.xp(), current.xpSent() || sendXp));
        }
        if (sendXp) {
            cashier.payXp(debt.player(), debt.xp()).whenComplete((paid, error) -> xpAnswered(key, debt, error));
        }
    }

    private synchronized boolean startCoins(String key) {
        return coinsInFlight.add(key);
    }

    private synchronized void coinsAnswered(String key, Debt debt, Throwable error) {
        coinsInFlight.remove(key);
        if (error == null) {
            update(key, Debt::withoutCoins);
        } else {
            LOGGER.warn("Could not pay {} event coins to {}, they stay pending", debt.coins(), debt.player(), error);
        }
    }

    private void xpAnswered(String key, Debt debt, Throwable error) {
        if (error == null) {
            update(key, current -> current.withXp(0, false));
        } else {
            LOGGER.warn("Could not give {} event XP to {}, it stays pending", debt.xp(), debt.player(), error);
            update(key, current -> current.withXp(current.xp(), false));
        }
    }

    // Answers can arrive on the database thread of another mod while the server stops.
    private synchronized void update(String key, UnaryOperator<Debt> change) {
        debts.computeIfPresent(key, (same, current) -> {
            Debt changed = change.apply(current);
            return changed.settled() ? null : changed;
        });
        save();
    }

    private void save() {
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(temporary, GSON.toJson(debts, CONTENT.getType()) + "\n");
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            LOGGER.error("Could not save the pending event rewards to {}, a restart now would lose or repeat them", file, e);
        }
    }
}
