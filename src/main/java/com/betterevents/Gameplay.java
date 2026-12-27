package com.betterevents;

import com.mojang.logging.LogUtils;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.event.CommandEvent;
import net.neoforged.neoforge.event.ServerChatEvent;
import net.neoforged.neoforge.event.brewing.PlayerBrewedPotionEvent;
import net.neoforged.neoforge.event.brewing.PotionBrewEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.ItemFishedEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import org.slf4j.Logger;

/** Translates NeoForge and Cobblemon harvest events into round scoring and keeps quiz answers out of chat. */
public final class Gameplay {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int POTION_SLOTS = 3;
    private static final Set<String> TREASURE =
            Set.of("minecraft:name_tag", "minecraft:nautilus_shell", "minecraft:saddle", "minecraft:enchanted_book");
    // Group 1 is the text others would read; the recipient of a private message is not part of it.
    private static final Pattern SPEAKING_COMMAND = Pattern.compile(
            "/?(?:[^ :]+:)?(?:me|g|say|nickname|nick|teammsg|tm|ftbteams msg|ap-chatbox|advancedperipherals chatbox"
                    + "|(?:msg|tell|w) +(?:\"[^\"]*\"|[^ ]+)) (.*)",
            Pattern.DOTALL);
    static final String RIGHT = "Right! Your reward comes when the round ends.";
    static final String ALREADY = "You already had it right. Your message was hidden so others can still guess.";
    static final String WRONG = "That is not the word, try again. Nobody saw your message.";
    static final String CLOSED = "Too late, the round is over. Nobody saw your message.";
    static final String NOT_SENT =
            "Not sent: that message could give the answer away. Type only your answer in chat to take part.";
    private static boolean harvestInstalled;

    private final BrewLedger brews = new BrewLedger();

    record Candidate(String itemId, boolean held, boolean plain, Runnable consume) {}

    public static int submit(Controller controller, ServerPlayer player) {
        if (!isReal(player)) {
            return 0;
        }
        Inventory inventory = player.getInventory();
        List<Candidate> candidates = new ArrayList<>();
        for (int slot = 0; slot < inventory.items.size(); slot++) {
            addCandidate(candidates, inventory, inventory.items.get(slot), slot == inventory.selected);
        }
        for (ItemStack stack : inventory.offhand) {
            addCandidate(candidates, inventory, stack, true);
        }
        int[] awarded = {0};
        controller.award(player, round -> {
            awarded[0] = submitEach(candidates, id -> round.submit(player.getUUID(), name(player), id));
            return awarded[0];
        });
        return awarded[0];
    }

    private static void addCandidate(List<Candidate> candidates, Inventory inventory, ItemStack stack, boolean held) {
        if (!stack.isEmpty()) {
            candidates.add(new Candidate(itemId(stack), held, stack.isComponentsPatchEmpty(), () -> {
                stack.shrink(1);
                inventory.setChanged();
            }));
        }
    }

    // Renamed, enchanted or filled items are only taken when held.
    static int submitEach(List<Candidate> candidates, ToIntFunction<String> scorer) {
        Set<String> tried = new HashSet<>();
        return candidates.stream()
                .filter(candidate -> candidate.held() || candidate.plain())
                .sorted(Comparator.comparing(Candidate::held).reversed())
                .filter(candidate -> tried.add(candidate.itemId()))
                .mapToInt(candidate -> {
                    int points = scorer.applyAsInt(candidate.itemId());
                    if (points > 0) {
                        candidate.consume().run();
                    }
                    return points;
                })
                .sum();
    }

    @SubscribeEvent
    public void onServerStarted(ServerStartedEvent event) {
        installHarvest();
    }

    // HIGHEST, because FTB Teams, Better-Discord-Link and Better-Map pass chat on at lower priorities.
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onChat(ServerChatEvent event) {
        String text = event.getRawText();
        if (BetterEvents.hideChat(text)) {
            event.setCanceled(true);
            ServerPlayer player = event.getPlayer();
            Controller controller = BetterEvents.controller();
            tell(player, privateLine(controller.current().filter(), text, () -> controller.answer(player, text)));
        }
    }

    // These commands reach other players without a ServerChatEvent.
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onCommand(CommandEvent event) {
        String command = event.getParseResults().getReader().getString();
        if (event.getParseResults().getContext().getSource().getEntity() instanceof ServerPlayer player
                && isReal(player) && BetterEvents.hideChat(spokenText(command))) {
            event.setCanceled(true);
            tell(player, NOT_SENT);
        }
    }

    static String spokenText(String command) {
        Matcher matcher = SPEAKING_COMMAND.matcher(command);
        return matcher.matches() ? matcher.group(1) : "";
    }

    static String privateLine(AnswerFilter filter, String text, Supplier<Controller.Submission> submit) {
        if (!filter.accepts(text) && !filter.scrambles(text)) {
            return NOT_SENT;
        }
        return switch (submit.get()) {
            case RIGHT -> RIGHT;
            case ALREADY -> ALREADY;
            case WRONG -> WRONG;
            case CLOSED -> CLOSED;
        };
    }

    private static void tell(ServerPlayer player, String line) {
        player.sendSystemMessage(Component.literal(line).withStyle(ChatFormatting.YELLOW));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onFished(ItemFishedEvent event) {
        boolean treasure = event.getDrops().stream().anyMatch(stack -> isTreasure(itemId(stack), isEnchanted(stack)));
        award(event.getEntity(), (round, player) -> round.fish(player.getUUID(), name(player),
                player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot(), treasure));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onDeath(LivingDeathEvent event) {
        String mobId = BuiltInRegistries.ENTITY_TYPE.getKey(event.getEntity().getType()).toString();
        award(event.getSource().getEntity(), (round, player) -> round.kill(player.getUUID(), name(player), mobId));
    }

    @SubscribeEvent
    public void onCrafted(PlayerEvent.ItemCraftedEvent event) {
        String item = itemId(event.getCrafting());
        award(event.getEntity(), (round, player) -> round.craft(player.getUUID(), name(player), item));
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void beforeBrew(PotionBrewEvent.Pre event) {
        brews.begin(potionIds(event));
    }

    @SubscribeEvent
    public void afterBrew(PotionBrewEvent.Post event) {
        brews.finish(craftRound(), potionIds(event));
    }

    @SubscribeEvent
    public void onPotionTaken(PlayerBrewedPotionEvent event) {
        String potion = potionId(event.getStack());
        if (isReal(event.getEntity()) && brews.take(craftRound(), potion)) {
            award(event.getEntity(), (round, player) -> round.craft(player.getUUID(), name(player), potion));
        }
    }

    static boolean isTreasure(String itemId, boolean enchanted) {
        return enchanted || TREASURE.contains(itemId);
    }

    private static boolean isEnchanted(ItemStack stack) {
        return !stack.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY).isEmpty()
                || !stack.getOrDefault(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY).isEmpty();
    }

    private static List<String> potionIds(PotionBrewEvent event) {
        List<String> ids = new ArrayList<>(POTION_SLOTS);
        for (int slot = 0; slot < Math.min(POTION_SLOTS, event.getLength()); slot++) {
            ids.add(potionId(event.getItem(slot)));
        }
        return ids;
    }

    private static String potionId(ItemStack stack) {
        return stack.getOrDefault(DataComponents.POTION_CONTENTS, PotionContents.EMPTY).potion()
                .flatMap(potion -> potion.unwrapKey())
                .map(key -> key.location().toString())
                .orElse("");
    }

    private static Round craftRound() {
        Controller controller = BetterEvents.controller();
        Round round = controller == null ? null : controller.current();
        return round != null && round.type() == EventType.PRECISION_CRAFT ? round : null;
    }

    // Cobblemon is optional, so its harvest events are bound by name.
    private static void installHarvest() {
        if (harvestInstalled || !ModList.get().isLoaded("cobblemon")) {
            return;
        }
        try {
            Class<?> events = Class.forName("com.cobblemon.mod.common.api.events.CobblemonEvents");
            Object apricorns = events.getField("APRICORN_HARVESTED").get(null);
            Object berries = events.getField("BERRY_HARVEST").get(null);
            Consumer<Object> onApricorn = harvester("com.cobblemon.mod.common.api.events.farming.ApricornHarvestEvent");
            Consumer<Object> onBerry = harvester("com.cobblemon.mod.common.api.events.berry.BerryHarvestEvent");
            Method subscribe = Class.forName("com.cobblemon.mod.common.api.reactive.Observable")
                    .getMethod("subscribe", Consumer.class);
            harvestInstalled = true;
            subscribe.invoke(apricorns, onApricorn);
            subscribe.invoke(berries, onBerry);
        } catch (ReflectiveOperationException | LinkageError e) {
            LOGGER.error("Cobblemon harvest events are incompatible; harvests will not score", e);
        }
    }

    private static Consumer<Object> harvester(String eventClass) throws ReflectiveOperationException {
        Method getPlayer = Class.forName(eventClass).getMethod("getPlayer");
        return event -> {
            try {
                award((Entity) getPlayer.invoke(event),
                        (round, player) -> round.harvest(player.getUUID(), name(player)));
            } catch (ReflectiveOperationException e) {
                LOGGER.error("Could not read the player of a Cobblemon harvest", e);
            }
        };
    }

    @FunctionalInterface
    private interface Scorer {
        int score(Round round, ServerPlayer player);
    }

    private static void award(Entity entity, Scorer scorer) {
        Controller controller = BetterEvents.controller();
        if (controller != null && controller.current() != null && isReal(entity)) {
            ServerPlayer player = (ServerPlayer) entity;
            controller.award(player, round -> scorer.score(round, player));
        }
    }

    // Some mods fake players without extending FakePlayer; those are never in the player list.
    private static boolean isReal(Entity entity) {
        return entity instanceof ServerPlayer player
                && !player.isFakePlayer()
                && player.server.getPlayerList().getPlayer(player.getUUID()) == player;
    }

    private static String name(ServerPlayer player) {
        return player.getGameProfile().getName();
    }

    private static String itemId(ItemStack stack) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
    }
}
