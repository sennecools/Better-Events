package com.betterevents;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.random.RandomGenerator;

final class RoundContent {
    static final String BREW_TARGET = "minecraft:strong_healing";

    static final List<List<String>> HUNT_CATEGORIES = List.of(
            List.of("minecraft:pumpkin", "minecraft:hay_block", "minecraft:egg", "minecraft:honey_bottle", "minecraft:cake"),
            List.of("minecraft:amethyst_shard", "minecraft:lapis_lazuli", "minecraft:raw_gold", "minecraft:diamond", "minecraft:calcite"),
            List.of("minecraft:cherry_log", "minecraft:sweet_berries", "minecraft:red_mushroom", "minecraft:vine", "minecraft:moss_block"),
            List.of("minecraft:slime_ball", "minecraft:ender_pearl", "minecraft:gunpowder", "minecraft:spider_eye", "minecraft:rabbit_hide"),
            List.of("minecraft:sea_pickle", "minecraft:pufferfish", "minecraft:kelp", "minecraft:glow_ink_sac", "minecraft:prismarine_shard"),
            List.of("minecraft:blaze_rod", "minecraft:magma_block", "minecraft:quartz", "minecraft:glowstone_dust", "minecraft:crimson_fungus"),
            List.of("minecraft:clock", "minecraft:lantern", "minecraft:painting", "minecraft:target", "minecraft:jukebox"));

    static final List<String> CRAFTS = List.of(
            "mekanism:steel_casing",
            "mekanism:metallurgic_infuser",
            "ae2:charger",
            "ae2:energy_acceptor",
            "sophisticatedbackpacks:backpack",
            "ironfurnaces:gold_furnace",
            "farmersdelight:cooking_pot",
            "minecraft:enchanting_table",
            "minecraft:ender_chest",
            "minecraft:hopper");

    static final List<String> BOUNTIES = List.of(
            "minecraft:zombie", "minecraft:skeleton", "minecraft:creeper", "minecraft:spider", "minecraft:enderman",
            "minecraft:witch", "minecraft:drowned", "minecraft:slime", "minecraft:blaze", "minecraft:magma_cube");

    static final List<String> CATCH_TYPES = List.of(
            "water", "normal", "grass", "flying", "bug", "poison", "fire", "ground", "rock", "electric", "psychic");

    private static final List<Question> MINECRAFT_QUESTIONS = List.of(
            question("How many Eyes of Ender fill an empty End portal frame?", "12", "twelve"),
            question("What is the minimum amount of obsidian for a Nether portal?", "10", "ten"),
            question("How many bookshelves does a maximum level enchanting table need?", "15", "fifteen"),
            question("How many wither skeleton skulls are needed to summon the Wither?", "3", "three"),
            question("How many shulker shells does a shulker box need?", "2", "two"),
            question("Which item tames a wolf?", "bone", "bones"),
            question("Which tameable animal scares creepers away?", "cat", "cats"),
            question("Which block do you smelt to get netherite scrap?", "ancient debris"),
            question("Which weapon is crafted with a heavy core?", "mace"),
            question("What does a pig turn into when lightning strikes it?", "zombified piglin", "zombie pigman"),
            question("What do creepers drop when killed by a player?", "gunpowder"),
            question("Which potion effect do you get by brewing a ghast tear into an awkward potion?", "regeneration", "regen"));

    private static final List<Question> ATM10_QUESTIONS = List.of(
            question("Which ATM ore generates in the Deep Dark biome?", "allthemodium", "allthemodium ore"),
            question("In which dimension does vibranium ore generate naturally in ATM10: Overworld, Nether or End?", "nether"),
            question("In which dimension does unobtainium ore generate naturally in ATM10: Overworld, Nether or End?", "end"),
            question("Which Allthemodium block takes you to the Mining Dimension?", "teleport pad"),
            question("Which mod adds the Steel Casing and the Metallurgic Infuser?", "mekanism"),
            question("Which mod adds the ME Drive?", "applied energistics 2", "applied energistics", "ae2"));

    private static final List<Question> ALLTHEMONS_QUESTIONS = List.of(
            question("Which apricorn colour is used to craft a regular Poké Ball?", "red", "red apricorn"),
            question("Which Pokémon does Magikarp evolve into?", "gyarados"),
            question("At which level does Magikarp evolve?", "20", "twenty", "level 20"),
            question("Which stone evolves Eevee into Jolteon?", "thunder stone", "thunder"),
            question("Which stone evolves Eevee into Vaporeon?", "water stone", "water"),
            question("Lucario is a Fighting type and which other type?", "steel"),
            question("Garchomp is a Dragon type and which other type?", "ground"),
            question("What is Snorlax's type?", "normal"));

    private static final List<String> MINECRAFT_WORDS = List.of(
            "creeper", "enderman", "obsidian", "redstone", "netherite", "villager", "enchantment", "beacon",
            "glowstone", "skeleton", "emerald", "pickaxe", "bedrock", "elytra", "shulker", "campfire");

    private static final List<String> ATM10_WORDS = List.of(
            "allthemodium", "vibranium", "unobtainium", "mekanism", "piglich", "backpack");

    private static final List<String> ALLTHEMONS_WORDS = List.of(
            "apricorn", "pikachu", "charizard", "snorlax", "gengar", "lucario", "eevee", "pokedex");

    private RoundContent() {
    }

    record Question(String text, Set<String> answers) {
        boolean accepts(String attempt) {
            return answers.contains(normalize(attempt));
        }
    }

    static List<Question> questions(String profile) {
        return forProfile(profile, MINECRAFT_QUESTIONS, ATM10_QUESTIONS, ALLTHEMONS_QUESTIONS);
    }

    static List<String> words(String profile) {
        return forProfile(profile, MINECRAFT_WORDS, ATM10_WORDS, ALLTHEMONS_WORDS);
    }

    static Question scramble(String word, RandomGenerator rng) {
        List<String> letters = new ArrayList<>(List.of(word.split("")));
        Collections.shuffle(letters, rng);
        if (String.join("", letters).equals(word)) {
            Collections.rotate(letters, 1);
        }
        String scrambled = String.join("", letters).toUpperCase(Locale.ROOT);
        return new Question("Unscramble this word: " + scrambled, Set.of(word));
    }

    static List<String> hunt(RandomGenerator rng) {
        return pick(HUNT_CATEGORIES, 5 + rng.nextInt(2), rng).stream().map(category -> pickOne(category, rng)).toList();
    }

    static List<String> crafts(RandomGenerator rng) {
        List<String> targets = new ArrayList<>(pick(CRAFTS, 4, rng));
        targets.add(BREW_TARGET);
        return List.copyOf(targets);
    }

    static <T> T pickOne(List<T> pool, RandomGenerator rng) {
        return pool.get(rng.nextInt(pool.size()));
    }

    static String normalize(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]+", " ")
                .strip()
                .replaceFirst("^(the|an|a) ", "");
    }

    private static <T> List<T> pick(List<T> pool, int count, RandomGenerator rng) {
        List<T> shuffled = new ArrayList<>(pool);
        Collections.shuffle(shuffled, rng);
        return List.copyOf(shuffled.subList(0, count));
    }

    private static <T> List<T> forProfile(String profile, List<T> shared, List<T> atm10, List<T> allthemons) {
        List<T> pool = new ArrayList<>(shared);
        switch (profile.toLowerCase(Locale.ROOT)) {
            case "atm10" -> pool.addAll(atm10);
            case "allthemons" -> pool.addAll(allthemons);
            default -> { }
        }
        return List.copyOf(pool);
    }

    private static Question question(String text, String... answers) {
        return new Question(text, Set.of(answers));
    }
}
