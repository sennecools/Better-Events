package com.betterevents;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AnswerFilterTest {
    private static final List<String> PROFILES = List.of("vanilla", "atm10", "allthemons");
    private static final List<String> ORDINARY_CHAT = List.of(
            "my friend forgot the password",
            "send me the calendar",
            "is anyone selling bread",
            "good morning everybody",
            "lol nice one",
            "rock&roll, R&D and Q&A for you&me",
            "?!",
            "");

    private static AnswerFilter word(String word) {
        return new AnswerFilter(List.of(word), true);
    }

    private static AnswerFilter trivia(String... answers) {
        return new AnswerFilter(List.of(answers), false);
    }

    private static List<AnswerFilter> everyRound() {
        List<AnswerFilter> filters = new ArrayList<>();
        for (String profile : PROFILES) {
            RoundContent.words(profile).forEach(word -> filters.add(word(word)));
            RoundContent.questions(profile).forEach(question ->
                    filters.add(new AnswerFilter(List.copyOf(question.answers()), false)));
        }
        return filters;
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "creeper", "CREEPER", "  Creeper!  ", "Cr\u00e9\u00e9per", "Cre\u0301eper", "c r e e p e r", "cree per",
            "c.r-e_e p!e/r", "**creeper**", "||creeper||", "cree\u200bper", "cree\u00adper",
            "\uff23\uff32\uff25\uff25\uff30\uff25\uff32", "the creeper", "A creeper", "an... creeper"})
    void acceptsTheAnswerInAnySpelling(String text) {
        assertTrue(word("creeper").accepts(text));
        assertTrue(word("creeper").conceals(text));
        assertFalse(word("creeper").scrambles(text));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "is it creeper?", "i think it's a CREEPER lol", "creeper creeper", "creepers", "Two Cr\u00e9\u00e9pers!",
            "the creeper's face", "it is c r e e p e r guys", "maybe cree-per then", "<:creeper:12345>", "say:creeper",
            "creeper1", "1creeper", "cree1per", "I vote &ccreeper42!"})
    void hidesTheAnswerInsideASentenceWithoutAcceptingIt(String text) {
        assertTrue(word("creeper").conceals(text));
        assertFalse(word("creeper").accepts(text));
        assertFalse(word("creeper").scrambles(text));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "friend", "my friend is here", "send it", "weekend", "endless", "the enderman", "then d", "an deal", "friends0", "weekend2"})
    void shortAnswersNeverMatchInsideOtherWords(String text) {
        assertFalse(trivia("end").conceals(text));
    }

    @Test
    void digitsHideWordGuessesWithoutScoringThem() {
        assertTrue(trivia("end").conceals("ends0"));
        assertTrue(trivia("end").conceals("e nd0"));
        assertFalse(trivia("end").accepts("e nd0"));
        assertTrue(word("diamond").conceals("daimond1"));
        assertFalse(word("diamond").scrambles("daimond1"));
        assertFalse(word("diamond").accepts("diamond1"));
    }

    @Test
    void longAnswersNeverMatchInsideOtherWordsOrAcrossWordParts() {
        assertFalse(trivia("sword").conceals("what is the password"));
        assertFalse(trivia("sword").conceals("swordfish"));
        assertFalse(trivia("sword").conceals("pass wording"));
        assertFalse(trivia("steel").conceals("he likes teelights"));
        assertFalse(trivia("water").conceals("underwaterfall"));
        assertFalse(trivia("normal").conceals("that is abnormal"));
        assertTrue(trivia("sword").conceals("a sword, please"));
    }

    @Test
    void matchesPluralsOfWordsButNotOfNumbers() {
        assertTrue(trivia("mace").conceals("two maces"));
        assertTrue(trivia("thunder stone").conceals("i have thunder stones"));
        assertTrue(word("piglich").conceals("pigliches"));
        assertTrue(word("piglich").conceals("piglichs"));
        assertFalse(trivia("mace").conceals("macedonia"));
        assertFalse(trivia("cat").conceals("cates"));
        assertFalse(trivia("ae2").conceals("ae2s"));
        assertFalse(trivia("20").conceals("back in 20s"));
        assertFalse(trivia("mace").accepts("maces"));
    }

    @Test
    void matchesAnswersOfSeveralWords() {
        AnswerFilter debris = trivia("ancient debris");
        for (String text : List.of("ancient debris", "Ancient-Debris", "ancientdebris", "the ancient debris")) {
            assertTrue(debris.accepts(text), text);
            assertTrue(debris.conceals(text), text);
        }
        assertTrue(debris.conceals("you smelt ancient debris for that"));
        for (String text : List.of("ancient", "debris", "ancient city", "debris ancient", "ancient old debris", "ancient debrisfield")) {
            assertFalse(debris.conceals(text), text);
            assertFalse(debris.accepts(text), text);
        }
        assertTrue(trivia("applied energistics 2").accepts("Applied Energistics 2"));
        assertTrue(trivia("applied energistics 2").conceals("it's applied energistics2 i guess"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "&cmace", "&CMACE", "&#ff0000mace", "&#FF0000Mace", "m&ca&cce", "&lm&oa&rce", "&x&f&f&0&0&0&0mace", "\u00a7cmace",
            "is it&cmace?", "the &c&lmaces", "&cm a c e", "&cm\u00e1ce", "&\u200bcmace", "&#ff00mace", "#ff0000mace"})
    void hidesTheAnswerBehindColourCodesWithoutAcceptingIt(String text) {
        assertTrue(trivia("mace").conceals(text));
        assertFalse(trivia("mace").accepts(text));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "rock&roll", "cmace", "&gmace", "& cmace", "&#ff00grimace", "#ff0000macedonia", "&cmacedonia", "&cgrimace", "m&ca&cc", "&c&l"})
    void otherWordsAroundColourCodesStayVisible(String text) {
        assertFalse(trivia("mace").conceals(text));
    }

    @Test
    void readsAnAmpersandBothAsTextAndAsAColourCode() {
        assertTrue(trivia("cat").conceals("&cat"));
        assertTrue(trivia("cat").conceals("dog&cat"));
        assertTrue(trivia("cat").conceals("&ccat"));
        assertTrue(trivia("end").conceals("&end"));
        assertFalse(trivia("end").conceals("&cfriend"));
        assertTrue(trivia("12", "twelve").conceals("&c12"));
        assertTrue(trivia("ancient debris").conceals("&6ancient &6debris"));
        assertTrue(word("diamond").conceals("&cdnoimad"));
        assertTrue(word("diamond").conceals("dno&aimad"));
        assertFalse(word("diamond").scrambles("&cdnoimad"));
        assertFalse(word("diamond").conceals("&cemerald"));
    }

    @Test
    void matchesNumbersAsWholeTokens() {
        AnswerFilter twelve = trivia("12", "twelve");
        for (String text : List.of("12", "12!", "1 2", "Twelve", "\uff11\uff12")) {
            assertTrue(twelve.accepts(text), text);
            assertTrue(twelve.conceals(text), text);
        }
        assertTrue(twelve.conceals("i say 12 eyes"));
        for (String text : List.of("120", "312", "1.21.1", "1 20", "x12y", "13")) {
            assertFalse(twelve.conceals(text), text);
            assertFalse(twelve.accepts(text), text);
        }
        assertTrue(trivia("2", "two").conceals("2 stacks"));
        assertFalse(trivia("2", "two").conceals("my ae2 system has 20 drives"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"DNOIMAD", "daimond", "d\u00e1imond", "d-n-o-i-m-a-d", "nomad id", "Id, nomad!", "dnoi mad"})
    void recognisesTheLettersOfTheWord(String text) {
        assertTrue(word("diamond").scrambles(text));
        assertTrue(word("diamond").conceals(text));
        assertFalse(word("diamond").accepts(text));
        assertFalse(trivia("diamond").scrambles(text));
        assertFalse(trivia("diamond").conceals(text));
    }

    @Test
    void hidesTheLettersOfTheWordInsideASentenceWithoutCountingATry() {
        for (String text : List.of("is it daimond?", "what is DNOIMAD", "a nomad id card", "hmm d n o i m a d hmm")) {
            assertTrue(word("diamond").conceals(text), text);
            assertFalse(word("diamond").scrambles(text), text);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "diamon", "nomad", "dnoimadx", "diamndd", "diamoond", "daimonds", "my nomad idea", "xdaimondx", "emerald", "obsidian",
            "is it gold?", "daimondx1"})
    void otherLettersStayVisible(String text) {
        assertFalse(word("diamond").scrambles(text));
        assertFalse(word("diamond").conceals(text));
        assertFalse(word("diamond").accepts(text));
    }

    @Test
    void countsRepeatedLetters() {
        assertTrue(word("eevee").conceals("eeeve"));
        assertTrue(word("eevee").conceals("ee v ee"));
        for (String text : List.of("eevve", "eeve", "eeeeve", "eve", "eeeee")) {
            assertFalse(word("eevee").conceals(text), text);
        }
    }

    @Test
    void hidesEveryConfiguredWordAndAnswer() {
        for (String profile : PROFILES) {
            for (String word : RoundContent.words(profile)) {
                AnswerFilter filter = word(word);
                String rotated = word.substring(1) + word.charAt(0);
                assertTrue(filter.accepts(word.toUpperCase(Locale.ROOT)), word);
                assertTrue(filter.conceals("guess: " + String.join(" ", word.split("")) + " ok"), word);
                assertTrue(filter.conceals("many " + word + "s"), word);
                assertTrue(filter.scrambles(rotated), word);
                assertTrue(filter.conceals("not " + rotated + " then"), word);
            }
            for (RoundContent.Question question : RoundContent.questions(profile)) {
                AnswerFilter filter = new AnswerFilter(List.copyOf(question.answers()), false);
                for (String answer : question.answers()) {
                    assertTrue(filter.accepts("The " + answer + "!"), answer);
                    assertTrue(filter.conceals("guess: " + answer.toUpperCase(Locale.ROOT) + ", ok"), answer);
                }
            }
        }
    }

    @Test
    void ordinaryChatStaysVisibleInEveryRound() {
        for (AnswerFilter filter : everyRound()) {
            for (String text : ORDINARY_CHAT) {
                assertFalse(filter.conceals(text), text);
                assertFalse(filter.accepts(text), text);
                assertFalse(filter.scrambles(text), text);
            }
        }
    }

    @Test
    void findsTheAnswerAtTheEndOfALongMessage() {
        assertTrue(word("creeper").conceals("x ".repeat(1_000) + "creeper"));
        assertFalse(word("creeper").conceals("x ".repeat(1_000) + "creep"));
    }

    @Test
    void emptyFilterHidesNothing() {
        for (String text : List.of("creeper", "12", "", " ", "the")) {
            assertFalse(AnswerFilter.NONE.accepts(text), text);
            assertFalse(AnswerFilter.NONE.scrambles(text), text);
            assertFalse(AnswerFilter.NONE.conceals(text), text);
        }
        assertFalse(word("creeper").accepts("the"));
    }

    @Test
    void keepsItsOwnAnswersAndRejectsUnusableOnes() {
        List<String> answers = new ArrayList<>(List.of("bone"));
        AnswerFilter filter = new AnswerFilter(answers, false);
        answers.set(0, "cat");
        assertTrue(filter.conceals("bone"));
        assertFalse(filter.conceals("cat"));
        assertThrows(IllegalArgumentException.class, () -> trivia("?!"));
        assertThrows(IllegalArgumentException.class, () -> trivia(""));
    }
}
