package com.betterevents;

import com.betterevents.Config.Reward;
import com.betterevents.Config.Table;
import com.mojang.logging.LogUtils;
import net.minecraft.commands.CommandSource;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.items.ItemHandlerHelper;
import org.slf4j.Logger;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Rewards {

    private static final Logger LOGGER = LogUtils.getLogger();

    private Rewards() {
    }

    /** Call once per finished round, on the server thread. */
    public static void pay(MinecraftServer server, Config config, Round round) {
        List<Round.Entry> scorers = scorers(round.standings());
        Map<UUID, Reward> payouts = payouts(config.activeRewards(), scorers,
                communityGoalMet(config.communityGoal(), round.total()));
        Optional<Economy> economy = Economy.find();
        boolean leveling = ModList.get().isLoaded("betterleveling");
        for (Round.Entry scorer : scorers) {
            Reward reward = payouts.get(scorer.id());
            giveItems(server, scorer, reward.items());
            if (reward.coins() > 0) {
                economy.ifPresent(coins -> giveCoins(server, coins, round, scorer, reward.coins()));
            }
            if (leveling && reward.xp() > 0) {
                giveXp(server, scorer, reward.xp());
            }
        }
    }

    static List<Round.Entry> scorers(List<Round.Entry> standings) {
        return standings.stream().filter(entry -> entry.points() >= 1).toList();
    }

    static boolean communityGoalMet(int goal, int total) {
        return goal > 0 && total >= goal;
    }

    static Map<UUID, Reward> payouts(Table table, List<Round.Entry> scorers, boolean communityGoalMet) {
        List<Reward> places = List.of(table.first(), table.second(), table.third());
        Map<UUID, Reward> payouts = new LinkedHashMap<>();
        for (int index = 0; index < scorers.size(); index++) {
            Reward reward = index < places.size() ? plus(table.participation(), places.get(index)) : table.participation();
            payouts.put(scorers.get(index).id(), communityGoalMet ? plus(reward, table.communityGoal()) : reward);
        }
        return payouts;
    }

    private static Reward plus(Reward left, Reward right) {
        Map<String, Integer> items = new LinkedHashMap<>(left.items());
        right.items().forEach((id, count) -> items.merge(id, count, Integer::sum));
        return new Reward(left.coins() + right.coins(), left.xp() + right.xp(), items);
    }

    private static void giveItems(MinecraftServer server, Round.Entry scorer, Map<String, Integer> items) {
        ServerPlayer player = server.getPlayerList().getPlayer(scorer.id());
        if (player == null) {
            if (!items.isEmpty()) {
                LOGGER.warn("{} is offline and did not receive event items {}", scorer.name(), items);
            }
            return;
        }
        items.forEach((id, count) -> {
            Optional<Item> item = BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(id));
            if (item.isEmpty()) {
                LOGGER.warn("Event reward item {} does not exist, check the reward table", id);
                return;
            }
            int stackSize = item.get().getDefaultMaxStackSize();
            for (int left = count; left > 0; left -= stackSize) {
                give(player, new ItemStack(item.get(), Math.min(left, stackSize)));
            }
        });
    }

    private static void give(ServerPlayer player, ItemStack stack) {
        // The inventory of a player on the death screen is discarded on respawn.
        if (player.isAlive()) {
            ItemHandlerHelper.giveItemToPlayer(player, stack);
        } else {
            player.spawnAtLocation(stack);
        }
    }

    private static void giveCoins(MinecraftServer server, Economy economy, Round round, Round.Entry scorer, long coins) {
        economy.deposit(scorer.id(), coins, "Better-Events " + round.type().id(), depositKey(round, scorer.id()))
                .whenComplete((paid, error) -> {
                    if (error != null) {
                        LOGGER.error("Could not pay {} event coins to {}", coins, scorer.name(), error);
                        return;
                    }
                    server.execute(() -> {
                        ServerPlayer player = server.getPlayerList().getPlayer(scorer.id());
                        if (player != null) {
                            player.sendSystemMessage(Component.literal("Event reward: " + paid));
                        }
                    });
                });
    }

    private static String depositKey(Round round, UUID player) {
        return "betterevents:" + round.startMillis() + ":" + round.type().id() + ":" + player;
    }

    // Better-Leveling's public API is read-only; this admin command is its supported way to grant XP.
    private static void giveXp(MinecraftServer server, Round.Entry scorer, long xp) {
        server.getCommands().performPrefixedCommand(
                server.createCommandSourceStack().withSource(new FailureLog(scorer.name())),
                "leveladmin addxp " + scorer.name() + " " + xp);
    }

    private record FailureLog(String player) implements CommandSource {
        @Override
        public void sendSystemMessage(Component message) {
            LOGGER.error("Could not give event XP to {}: {}", player, message.getString());
        }

        @Override
        public boolean acceptsSuccess() {
            return false;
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

        static Optional<Economy> find() {
            if (!ModList.get().isLoaded("simpleeconomy")) {
                return Optional.empty();
            }
            try {
                Class<?> type = Class.forName(API);
                Optional<?> api = (Optional<?>) type.getMethod("getIfAvailable").invoke(null);
                if (api.isEmpty()) {
                    LOGGER.error("SimpleEconomy is not running, no event coins were paid");
                }
                return api.map(running -> new Economy(type, running));
            } catch (ReflectiveOperationException | LinkageError e) {
                LOGGER.error("Incompatible SimpleEconomy API, no event coins were paid", e);
                return Optional.empty();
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
