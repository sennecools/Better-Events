package com.betterevents;

import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

import java.lang.invoke.MethodType;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/** Subscribes to Cobblemon events by reflection; the full API is resolved before subscribing. */
final class CobblemonHooks {

    private static final Logger LOG = LogUtils.getLogger();
    private static final String COMMON = "com.cobblemon.mod.common.";
    private static final String API = COMMON + "api.";

    private CobblemonHooks() {
    }

    record Capture(Object player, String species, Set<String> types, int ivTotal, boolean shiny) {
    }

    record Victory(UUID player, int ownLevel, int opponentLevel) {
    }

    @FunctionalInterface
    interface Classes {
        Class<?> find(String name) throws ClassNotFoundException;
    }

    static void onCapture(Classes classes, Consumer<Capture> sink) throws ReflectiveOperationException {
        Class<?> event = classes.find(API + "events.pokemon.PokemonCapturedEvent");
        Class<?> pokemon = classes.find(COMMON + "pokemon.Pokemon");
        Getter<Object> player = getter(event, "getPlayer", Object.class);
        Getter<Object> caught = getter(event, "getPokemon", Object.class);
        Getter<Object> species = getter(pokemon, "getSpecies", Object.class);
        Getter<Object> speciesId = getter(classes.find(COMMON + "pokemon.Species"), "getResourceIdentifier", Object.class);
        Getter<Iterable> types = getter(pokemon, "getTypes", Iterable.class);
        Getter<String> typeName = getter(classes.find(API + "types.ElementalType"), "getName", String.class);
        Getter<Object> ivs = getter(pokemon, "getIvs", Object.class);
        Getter<Integer> ivTotal = getter(classes.find(COMMON + "pokemon.IVs"), "total", Integer.class);
        Getter<Boolean> shiny = getter(pokemon, "getShiny", Boolean.class);

        subscribe(classes, "POKEMON_CAPTURED", captured -> {
            Object target = caught.of(captured);
            Set<String> typeNames = new LinkedHashSet<>();
            for (Object type : types.of(target)) {
                typeNames.add(typeName.of(type).toLowerCase(Locale.ROOT));
            }
            sink.accept(new Capture(player.of(captured), speciesId.of(species.of(target)).toString(),
                    Set.copyOf(typeNames), ivTotal.of(ivs.of(target)), shiny.of(target)));
        });
    }

    static void onVictory(Classes classes, Consumer<Victory> sink) throws ReflectiveOperationException {
        Class<?> event = classes.find(API + "events.battles.BattleVictoryEvent");
        Class<?> actor = classes.find(API + "battles.model.actor.BattleActor");
        Getter<Boolean> wildCapture = getter(event, "getWasWildCapture", Boolean.class);
        Getter<List> winners = getter(event, "getWinners", List.class);
        Getter<List> losers = getter(event, "getLosers", List.class);
        Getter<Iterable> playerIds = getter(actor, "getPlayerUUIDs", Iterable.class);
        Getter<List> team = getter(actor, "getPokemonList", List.class);
        Getter<Object> effected = getter(classes.find(COMMON + "battles.pokemon.BattlePokemon"), "getEffectedPokemon", Object.class);
        Getter<Integer> level = getter(classes.find(COMMON + "pokemon.Pokemon"), "getLevel", Integer.class);

        subscribe(classes, "BATTLE_VICTORY", victory -> {
            if (wildCapture.of(victory)) {
                return;
            }
            OptionalInt opponent = highestLevel(losers.of(victory), team, effected, level);
            if (opponent.isEmpty()) {
                return;
            }
            for (Object winner : winners.of(victory)) {
                OptionalInt own = highestLevel(List.of(winner), team, effected, level);
                if (own.isEmpty()) {
                    continue;
                }
                for (Object id : playerIds.of(winner)) {
                    sink.accept(new Victory((UUID) id, own.getAsInt(), opponent.getAsInt()));
                }
            }
        });
    }

    private static OptionalInt highestLevel(List<?> actors, Getter<List> team, Getter<Object> effected, Getter<Integer> level) {
        return actors.stream()
                .flatMap(actor -> ((List<?>) team.of(actor)).stream())
                .mapToInt(member -> level.of(effected.of(member)))
                .max();
    }

    private static void subscribe(Classes classes, String channel, Consumer<Object> handler) throws ReflectiveOperationException {
        Class<?> priority = classes.find(API + "Priority");
        // LOWEST runs last, so changes other mods make to a caught Pokemon are scored.
        Object lowest = priority.getField("LOWEST").get(null);
        Method subscribe = classes.find(API + "reactive.Observable").getMethod("subscribe", priority, Consumer.class);
        Object observable = classes.find(API + "events.CobblemonEvents").getField(channel).get(null);
        subscribe.invoke(Objects.requireNonNull(observable, channel), lowest, guarded(channel, handler));
    }

    private static Consumer<Object> guarded(String channel, Consumer<Object> handler) {
        return event -> {
            try {
                handler.accept(event);
            } catch (RuntimeException | LinkageError e) {
                LOG.error("Cobblemon {} event could not be scored", channel, e);
            }
        };
    }

    private static <T> Getter<T> getter(Class<?> owner, String name, Class<T> type) throws NoSuchMethodException {
        Method method = owner.getMethod(name);
        Class<?> actual = MethodType.methodType(method.getReturnType()).wrap().returnType();
        if (!type.isAssignableFrom(actual)) {
            throw new NoSuchMethodException(method + " does not return " + type.getName());
        }
        return new Getter<>(method, type);
    }

    private record Getter<T>(Method method, Class<T> type) {

        T of(Object target) {
            try {
                return Objects.requireNonNull(type.cast(method.invoke(target)), method::toString);
            } catch (IllegalAccessException e) {
                throw new IllegalStateException("Cannot call " + method, e);
            } catch (InvocationTargetException e) {
                throw new IllegalStateException(method + " failed", e.getCause());
            }
        }
    }
}
