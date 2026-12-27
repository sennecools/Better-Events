package com.betterevents;

import java.text.Normalizer;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Immutable, so any thread may use it. Matches whole words only: "friend" never gives away "end". */
final class AnswerFilter {
    private static final Pattern INVISIBLE = Pattern.compile("[\\p{M}\\p{Cf}]+");
    private static final Pattern SEPARATORS = Pattern.compile("[^\\p{L}\\p{N}]+");
    private static final Pattern COLOUR_CODE = Pattern.compile("[&\u00a7](?:#[0-9a-f]{6}|[0-9a-fk-orxz])");
    private static final Pattern DIGIT = Pattern.compile("\\p{N}");
    private static final Pattern SIBILANT_END = Pattern.compile("(?:s|x|z|ch|sh)$");
    private static final Set<String> ARTICLES = Set.of("the", "a", "an");

    static final AnswerFilter NONE = new AnswerFilter(List.of(), false);

    private final Set<String> answers;
    private final Set<String> spoilers;
    private final Set<String> anagrams;
    private final int longest;

    AnswerFilter(List<String> answers, boolean sameLetters) {
        this.answers = answers.stream().map(AnswerFilter::key).collect(Collectors.toUnmodifiableSet());
        this.spoilers = withPlurals(this.answers);
        this.anagrams = sameLetters
                ? this.answers.stream().map(AnswerFilter::letters).collect(Collectors.toUnmodifiableSet())
                : Set.of();
        this.longest = spoilers.stream().mapToInt(String::length).max().orElse(0);
    }

    boolean accepts(String text) {
        List<String> tokens = tokens(text);
        return answers.contains(String.join("", tokens))
                || !tokens.isEmpty() && ARTICLES.contains(tokens.getFirst())
                        && answers.contains(String.join("", tokens.subList(1, tokens.size())));
    }

    boolean scrambles(String text) {
        return anagrams.contains(letters(String.join("", tokens(text)))) && !accepts(text);
    }

    boolean conceals(String text) {
        String plain = plain(text);
        // Both readings count: "&cmace" hides "mace" behind a code, but "&cat" is the word "cat".
        if (revealed(plain)) {
            return true;
        }
        String stripped = COLOUR_CODE.matcher(plain).replaceAll(" ");
        return !plain.equals(stripped) && revealed(stripped);
    }

    private boolean revealed(String plain) {
        if (revealed(split(plain))) {
            return true;
        }
        // Also hide "creeper1" and "cree1per". This second pass has no digits,
        // so a numeric answer still needs an exact match in the first pass.
        String words = DIGIT.matcher(plain).replaceAll(" ");
        return !plain.equals(words) && revealed(split(words));
    }

    private boolean revealed(List<String> tokens) {
        for (int start = 0; start < tokens.size(); start++) {
            StringBuilder run = new StringBuilder();
            for (int end = start; end < tokens.size() && run.length() < longest; end++) {
                String joined = run.append(tokens.get(end)).toString();
                if (spoilers.contains(joined) || anagrams.contains(letters(joined))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static Set<String> withPlurals(Set<String> answers) {
        Set<String> words = new HashSet<>(answers);
        for (String answer : answers) {
            if (DIGIT.matcher(answer).find()) {
                continue;
            }
            words.add(answer + "s");
            if (SIBILANT_END.matcher(answer).find()) {
                words.add(answer + "es");
            }
        }
        return Set.copyOf(words);
    }

    private static String key(String answer) {
        String key = String.join("", tokens(answer));
        if (key.isEmpty()) {
            throw new IllegalArgumentException("An answer needs at least one letter or digit");
        }
        return key;
    }

    private static List<String> tokens(String text) {
        return split(plain(text));
    }

    private static String plain(String text) {
        return INVISIBLE.matcher(Normalizer.normalize(text, Normalizer.Form.NFKD)).replaceAll("").toLowerCase(Locale.ROOT);
    }

    private static List<String> split(String plain) {
        return SEPARATORS.splitAsStream(plain).filter(token -> !token.isEmpty()).toList();
    }

    private static String letters(String word) {
        return word.codePoints().sorted()
                .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();
    }
}
