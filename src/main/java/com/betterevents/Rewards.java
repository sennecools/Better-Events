package com.betterevents;

import com.betterevents.Config.Reward;
import com.betterevents.Config.Table;
import com.betterevents.PendingRewards.Debt;
import com.mojang.logging.LogUtils;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSource;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;
import net.neoforged.neoforge.items.wrapper.PlayerMainInvWrapper;
import org.slf4j.Logger;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Rewards {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String PENDING_FILE = "data/betterevents/pending-rewards.json";
    private static final int PODIUM_PLACES = 3;

    private static MinecraftServer pendingOwner;
    private static PendingRewards pending;

    private Rewards() {
    }

    /** Call once per finished round, on the server thread; while the server stops the rewards are only saved. */
    public static void pay(MinecraftServer server, Config config, Round round) {
        boolean coins = ModList.get().isLoaded("simpleeconomy");
        boolean xp = ModList.get().isLoaded("betterleveling");
        Map<String, Debt> owed = new LinkedHashMap<>();
        payouts(config, round).forEach((player, reward) -> {
            Debt debt = new Debt(player, round.type().id(), coins ? reward.coins() : 0, xp ? reward.xp() : 0, false,
                    registered(reward.items()));
            if (!debt.settled()) {
                owed.put(depositKey(round, player), debt);
            }
        });
        PendingRewards rewards = pending(server);
        rewards.add(owed);
        rewards.settleAll(new ServerCashier(server));
    }

    /** Pays what the player still gets from earlier events. Safe to call at any time on the server thread. */
    public static void deliverPending(ServerPlayer player) {
        try {
            pending(player.server).settle(player.getUUID(), new ServerCashier(player.server));
        } catch (RuntimeException e) {
            LOGGER.error("Could not deliver the pending event rewards of {}", player.getScoreboardName(), e);
        }
    }

    private static PendingRewards pending(MinecraftServer server) {
        if (pendingOwner != server) {
            pending = PendingRewards.load(server.getWorldPath(LevelResource.ROOT).resolve(PENDING_FILE));
            pendingOwner = server;
        }
        return pending;
    }

    static boolean communityGoalMet(int goal, int total) {
        return goal > 0 && total >= goal;
    }

    static Map<UUID, Reward> payouts(Config config, Round round) {
        Map<UUID, Reward> payouts = new LinkedHashMap<>();
        int place = 0;
        for (Round.Entry entry : round.standings()) {
            place++;
            if (entry.points() >= 1) {
                payouts.put(entry.id(), reward(config, round, entry.id(), place));
            }
        }
        return payouts;
    }

    /** The amount this player has in payouts, NONE without points. */
    static Reward earned(Config config, Round round, UUID player) {
        return round.score(player) >= 1 ? reward(config, round, player, round.rank(player)) : Reward.NONE;
    }

    private static Reward reward(Config config, Round round, UUID player, int place) {
        Table table = config.activeRewards();
        Reward reward = switch (round.type().mode()) {
            case RANKING -> place <= PODIUM_PLACES ? table.place(place) : table.participation();
            case FINISH, ANSWER -> round.reached(player) ? config.goalReward(round.type()) : table.participation();
        };
        boolean community = communityGoalMet(config.communityGoal(round.type()), round.total());
        return community ? plus(reward, table.communityGoal()) : reward;
    }

    private static Reward plus(Reward left, Reward right) {
        Map<String, Integer> items = new LinkedHashMap<>(left.items());
        right.items().forEach((id, count) -> items.merge(id, count, Integer::sum));
        return new Reward(left.coins() + right.coins(), left.xp() + right.xp(), items);
    }

    static String depositKey(Round round, UUID player) {
        return "betterevents:" + round.startMillis() + ":" + round.type().id() + ":" + player;
    }

    private static Map<String, Integer> registered(Map<String, Integer> items) {
        Map<String, Integer> known = new LinkedHashMap<>(items);
        known.keySet().removeIf(id -> {
            boolean missing = item(id).isEmpty();
            if (missing) {
                LOGGER.warn("Event reward item {} does not exist, check the reward table", id);
            }
            return missing;
        });
        return known;
    }

    private static Optional<Item> item(String id) {
        return Optional.ofNullable(ResourceLocation.tryParse(id)).flatMap(BuiltInRegistries.ITEM::getOptional);
    }

    /** Returns the items that did not fit; nothing is dropped into the world. */
    static Map<String, Integer> insert(IItemHandler inventory, Map<String, Integer> items) {
        Map<String, Integer> left = new LinkedHashMap<>();
        items.forEach((id, count) -> {
            int rest = item(id).map(item -> insert(inventory, item, count)).orElse(count);
            if (rest > 0) {
                left.put(id, rest);
            }
        });
        return left;
    }

    private static int insert(IItemHandler inventory, Item item, int count) {
        int left = count;
        int refused = 0;
        while (left > 0 && refused == 0) {
            int size = Math.min(left, item.getDefaultMaxStackSize());
            refused = ItemHandlerHelper.insertItemStacked(inventory, new ItemStack(item, size), false).getCount();
            left -= size - refused;
        }
        return left;
    }

    static Map<String, Integer> minus(Map<String, Integer> items, Map<String, Integer> left) {
        Map<String, Integer> given = new LinkedHashMap<>(items);
        left.forEach((id, count) -> given.merge(id, -count, (all, rest) -> all + rest == 0 ? null : all + rest));
        return given;
    }

    private record ServerCashier(MinecraftServer server) implements PendingRewards.Cashier {
        @Override
        public boolean open() {
            return server.isRunning();
        }

        @Override
        public boolean online(UUID player) {
            return server.getPlayerList().getPlayer(player) != null;
        }

        @Override
        public CompletableFuture<?> payCoins(UUID player, long coins, String event, String key) {
            CompletableFuture<String> deposit;
            try {
                deposit = Economy.connect().deposit(player, coins, "Better-Events " + event, key);
            } catch (IllegalStateException e) {
                return CompletableFuture.failedFuture(e);
            }
            deposit.thenAccept(paid -> tell(player, "Event reward: " + paid));
            return deposit;
        }

        // Better-Leveling's public API is read-only; this admin command is its supported way to grant XP.
        @Override
        public CompletableFuture<?> payXp(UUID player, long xp) {
            CompletableFuture<Void> answer = new CompletableFuture<>();
            String name = server.getPlayerList().getPlayer(player).getScoreboardName();
            server.getCommands().performPrefixedCommand(
                    server.createCommandSourceStack().withSource(new CommandAnswer(answer)),
                    "leveladmin addxp " + name + " " + xp);
            return answer;
        }

        @Override
        public Map<String, Integer> giveItems(UUID id, Map<String, Integer> items) {
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            // The inventory of a player on the death screen is discarded on respawn.
            boolean alive = player.isAlive();
            Map<String, Integer> left = alive ? insert(new PlayerMainInvWrapper(player.getInventory()), items) : items;
            tellItems(id, "Event reward: ", minus(items, left), "");
            tellItems(id, "Event reward kept for you: ", left, alive
                    ? ". Make room in your inventory. You get it when you join again or when the next event ends."
                    : ". You get it when you respawn.");
            return left;
        }

        private void tellItems(UUID player, String before, Map<String, Integer> items, String after) {
            String text = EventText.reward(new Reward(0, 0, items), mod -> false);
            if (!text.isEmpty()) {
                tell(player, before + text + after);
            }
        }

        // Queued, so it runs on the server thread and after the results of the event.
        private void tell(UUID id, String text) {
            server.tell(new TickTask(server.getTickCount(), () -> {
                ServerPlayer player = server.getPlayerList().getPlayer(id);
                if (player != null) {
                    player.sendSystemMessage(Component.literal(text));
                }
            }));
        }
    }

    /** The answer of a command that can finish later; vanilla sends a failure in red and a success without colour. */
    record CommandAnswer(CompletableFuture<Void> answer) implements CommandSource {
        private static final TextColor FAILURE = TextColor.fromLegacyFormat(ChatFormatting.RED);

        @Override
        public void sendSystemMessage(Component message) {
            if (FAILURE.equals(message.getStyle().getColor())) {
                answer.completeExceptionally(new IllegalStateException(message.getString()));
            } else {
                answer.complete(null);
            }
        }

        @Override
        public boolean acceptsSuccess() {
            return true;
        }

        @Override
        public boolean acceptsFailure() {
            return true;
        }

        @Override
        public boolean shouldInformAdmins() {
            return false;
        }
    }

    record Economy(Class<?> type, Object api) {
        private static final String API = "com.simpleeconomy.api.SimpleEconomyAPI";
        private static final Pattern SMALLEST_UNIT = Pattern.compile("(?<![0-9.,])(?:0\\.(0{0,5}1)|1)(?![0-9.,])");

        static Economy connect() {
            if (!ModList.get().isLoaded("simpleeconomy")) {
                throw new IllegalStateException("SimpleEconomy is not installed");
            }
            try {
                Class<?> type = Class.forName(API);
                Optional<?> api = (Optional<?>) type.getMethod("getIfAvailable").invoke(null);
                return new Economy(type, api.orElseThrow(() -> new IllegalStateException("SimpleEconomy is not running")));
            } catch (ReflectiveOperationException | LinkageError e) {
                throw new IllegalStateException("incompatible SimpleEconomy API", e);
            }
        }

        /** Completes with the formatted amount, or exceptionally when SimpleEconomy did not commit the deposit. */
        CompletableFuture<String> deposit(UUID player, long coins, String reason, String key) {
            try {
                long amount = Math.multiplyExact(coins, scale(format(1)));
                String formatted = format(amount);
                CompletableFuture<?> result = (CompletableFuture<?>) type
                        .getMethod("deposit", UUID.class, long.class, String.class, String.class)
                        .invoke(api, player, amount, reason, key);
                return result.thenApply(outcome -> {
                    requireSuccess(outcome);
                    return formatted;
                });
            } catch (ReflectiveOperationException | RuntimeException e) {
                return CompletableFuture.failedFuture(e);
            }
        }

        private String format(long amount) throws ReflectiveOperationException {
            return (String) type.getMethod("format", long.class).invoke(api, amount);
        }

        // SimpleEconomy takes minor units but exposes its decimals only through format().
        static long scale(String formattedOne) {
            Matcher matcher = SMALLEST_UNIT.matcher(formattedOne);
            if (!matcher.find()) {
                throw new IllegalStateException("cannot read currency decimals from " + formattedOne);
            }
            int decimals = matcher.group(1) == null ? 0 : matcher.group(1).length();
            if (matcher.find()) {
                throw new IllegalStateException("ambiguous currency format " + formattedOne);
            }
            long scale = 1;
            for (int digit = 0; digit < decimals; digit++) {
                scale *= 10;
            }
            return scale;
        }

        private static void requireSuccess(Object result) {
            try {
                Object status = result.getClass().getMethod("status").invoke(result);
                if (!"SUCCESS".equals(((Enum<?>) status).name())) {
                    throw new IllegalStateException("SimpleEconomy answered " + status);
                }
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("incompatible SimpleEconomy result", e);
            }
        }
    }
}
