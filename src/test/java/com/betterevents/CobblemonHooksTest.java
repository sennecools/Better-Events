package com.betterevents;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class CobblemonHooksTest {

    private static final UUID ALICE = new UUID(0, 1);
    private static final UUID BOB = new UUID(0, 2);
    private static final String COMMON = "com.cobblemon.mod.common.";

    private final Map<String, Class<?>> classes = new HashMap<>(Map.ofEntries(
            Map.entry(COMMON + "api.Priority", Priority.class),
            Map.entry(COMMON + "api.reactive.Observable", Observable.class),
            Map.entry(COMMON + "api.events.CobblemonEvents", Events.class),
            Map.entry(COMMON + "api.events.pokemon.PokemonCapturedEvent", Captured.class),
            Map.entry(COMMON + "api.events.battles.BattleVictoryEvent", Won.class),
            Map.entry(COMMON + "api.battles.model.actor.BattleActor", Actor.class),
            Map.entry(COMMON + "api.types.ElementalType", Type.class),
            Map.entry(COMMON + "battles.pokemon.BattlePokemon", Member.class),
            Map.entry(COMMON + "pokemon.Pokemon", Mon.class),
            Map.entry(COMMON + "pokemon.Species", Species.class),
            Map.entry(COMMON + "pokemon.IVs", Ivs.class)));

    @BeforeEach
    void clearSubscriptions() {
        Events.POKEMON_CAPTURED.handlers.clear();
        Events.BATTLE_VICTORY.handlers.clear();
    }

    @Test
    void captureCarriesSpeciesLowercaseTypesIvTotalAndShiny() throws Exception {
        List<CobblemonHooks.Capture> seen = new ArrayList<>();
        CobblemonHooks.onCapture(this::find, seen::add);
        Object player = new Object();

        Events.POKEMON_CAPTURED.emit(new Captured(player, new Mon(new Species("cobblemon:charizard"),
                List.of(new Type("Fire"), new Type("Flying")), new Ivs(151), true, 40)));

        assertEquals(List.of(new CobblemonHooks.Capture(player, "cobblemon:charizard", Set.of("fire", "flying"), 151, true)), seen);
        assertEquals(List.of(Priority.LOWEST), Events.POKEMON_CAPTURED.priorities());
    }

    @Test
    void victoryUsesTheHighestLevelOfEachWinnerAndOfAllLosers() throws Exception {
        List<CobblemonHooks.Victory> seen = victories();

        Events.BATTLE_VICTORY.emit(new Won(
                List.of(actor(List.of(ALICE), 12, 30), actor(List.of(BOB), 50)),
                List.of(actor(List.of(), 20), actor(List.of(), 45, 5)), false));

        assertEquals(List.of(new CobblemonHooks.Victory(ALICE, 30, 45), new CobblemonHooks.Victory(BOB, 50, 45)), seen);
    }

    @Test
    void wildCapturesAreNotVictories() throws Exception {
        List<CobblemonHooks.Victory> seen = victories();

        Events.BATTLE_VICTORY.emit(new Won(List.of(actor(List.of(ALICE), 10)), List.of(actor(List.of(), 10)), true));

        assertTrue(seen.isEmpty());
    }

    @Test
    void nonPlayerWinnersAndEmptyTeamsScoreNothing() throws Exception {
        List<CobblemonHooks.Victory> seen = victories();

        Events.BATTLE_VICTORY.emit(new Won(List.of(actor(List.of(), 10)), List.of(actor(List.of(ALICE), 10)), false));
        Events.BATTLE_VICTORY.emit(new Won(List.of(actor(List.of(ALICE))), List.of(actor(List.of(), 10)), false));
        Events.BATTLE_VICTORY.emit(new Won(List.of(actor(List.of(ALICE), 10)), List.of(), false));

        assertTrue(seen.isEmpty());
    }

    @Test
    void failuresNeverEscapeIntoCobblemon() throws Exception {
        CobblemonHooks.onCapture(this::find, capture -> {
            throw new IllegalStateException("scoring failed");
        });

        assertDoesNotThrow(() -> Events.POKEMON_CAPTURED.emit(new Captured(new Object(),
                new Mon(new Species("cobblemon:eevee"), List.of(), new Ivs(0), false, 1))));
        assertDoesNotThrow(() -> Events.POKEMON_CAPTURED.emit(new Captured(new Object(), null)));
    }

    @Test
    void changedApiIsRejectedBeforeSubscribing() {
        classes.put(COMMON + "pokemon.IVs", RenamedIvs.class);
        assertThrows(NoSuchMethodException.class, () -> CobblemonHooks.onCapture(this::find, capture -> { }));
        classes.put(COMMON + "pokemon.IVs", RetypedIvs.class);
        assertThrows(NoSuchMethodException.class, () -> CobblemonHooks.onCapture(this::find, capture -> { }));
        classes.remove(COMMON + "battles.pokemon.BattlePokemon");
        assertThrows(ClassNotFoundException.class, () -> CobblemonHooks.onVictory(this::find, victory -> { }));

        assertTrue(Events.POKEMON_CAPTURED.handlers.isEmpty());
        assertTrue(Events.BATTLE_VICTORY.handlers.isEmpty());
    }

    private Class<?> find(String name) throws ClassNotFoundException {
        Class<?> type = classes.get(name);
        if (type == null) {
            throw new ClassNotFoundException(name);
        }
        return type;
    }

    private List<CobblemonHooks.Victory> victories() throws ReflectiveOperationException {
        List<CobblemonHooks.Victory> seen = new ArrayList<>();
        CobblemonHooks.onVictory(this::find, seen::add);
        return seen;
    }

    private static Actor actor(List<UUID> players, int... levels) {
        return new Actor(players, Arrays.stream(levels)
                .mapToObj(level -> new Member(new Mon(null, List.of(), null, false, level))).toList());
    }

    public enum Priority { HIGHEST, LOWEST }

    public interface Observable {
        Object subscribe(Priority priority, Consumer<Object> handler);
    }

    static final class Channel implements Observable {
        private final Map<Consumer<Object>, Priority> handlers = new HashMap<>();

        @Override
        public Object subscribe(Priority priority, Consumer<Object> handler) {
            handlers.put(handler, priority);
            return handler;
        }

        void emit(Object event) {
            handlers.keySet().forEach(handler -> handler.accept(event));
        }

        List<Priority> priorities() {
            return List.copyOf(handlers.values());
        }
    }

    public static final class Events {
        public static final Channel POKEMON_CAPTURED = new Channel();
        public static final Channel BATTLE_VICTORY = new Channel();
    }

    public record Captured(Object getPlayer, Mon getPokemon) {
    }

    public record Won(List<Actor> getWinners, List<Actor> getLosers, boolean getWasWildCapture) {
    }

    public record Actor(Iterable<UUID> getPlayerUUIDs, List<Member> getPokemonList) {
    }

    public record Member(Mon getEffectedPokemon) {
    }

    public record Mon(Species getSpecies, Iterable<Type> getTypes, Ivs getIvs, boolean getShiny, int getLevel) {
    }

    public record Species(String getResourceIdentifier) {
    }

    public record Type(String getName) {
    }

    public record Ivs(int total) {
    }

    public record RenamedIvs(int sum) {
    }

    public record RetypedIvs(String total) {
    }
}
