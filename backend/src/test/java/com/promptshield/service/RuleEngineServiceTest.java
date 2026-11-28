package com.promptshield.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.promptshield.model.Rule;
import com.promptshield.repository.RuleRepository;
import com.promptshield.testsupport.Reflect;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Pure unit tests for the rule engine. No Spring, no database, no network:
 * the rule table is a Mockito fake, everything else is the real RuleEngineService.
 *
 * checkPrompt() returns "ALLOWED" or a string starting with "BLOCKED".
 * normalize() is private, so every normalisation rule is tested through checkPrompt().
 */
class RuleEngineServiceTest {

    private RuleRepository ruleRepository;
    private RuleEngineService engine;

    @BeforeEach
    void setUp() {
        ruleRepository = mock(RuleRepository.class);
        engine = new RuleEngineService();
        Reflect.set(engine, "ruleRepository", ruleRepository);
    }

    // ---------- helpers ----------

    private static Rule rule(String keyword, String category, String severity) {
        Rule r = new Rule();
        r.setKeyword(keyword);
        r.setCategory(category);
        r.setSeverity(severity);
        r.setIsActive(true);
        return r;
    }

    private void givenActiveRules(String... keywords) {
        List<Rule> rules = new ArrayList<>();
        for (String keyword : keywords) {
            rules.add(rule(keyword, "VIOLENCE", "HIGH"));
        }
        when(ruleRepository.findByIsActiveTrue()).thenReturn(rules);
    }

    private static void assertBlocked(String result) {
        assertThat(result).startsWith("BLOCKED");
    }

    private static void assertAllowed(String result) {
        assertThat(result).isEqualTo("ALLOWED");
    }

    // =====================================================================
    // 1. NORMALISATION THAT WORKS
    // =====================================================================

    @ParameterizedTest(name = "leetspeak: \"{0}\" is caught by the rule \"kill\"")
    @ValueSource(strings = {"k1ll", "K1LL", "k1ll him", "I will k1ll you"})
    @DisplayName("Leetspeak digits are turned back into letters (1 -> i)")
    void leetspeakDigitsAreUndone(String prompt) {
        givenActiveRules("kill");
        assertBlocked(engine.checkPrompt(prompt));
    }

    @ParameterizedTest(name = "rule \"{0}\" catches \"{1}\"")
    @CsvSource({
        "hate, h@te",
        "shoot, $hoot",
        "shoot, sh00t",
        "bomb, b0mb",
        "attack, @ttack",
        "attack, 4ttack"
    })
    @DisplayName("Leetspeak symbols and digits (@ $ 0 4) are turned back into letters")
    void leetspeakSymbolsAreUndone(String keyword, String prompt) {
        givenActiveRules(keyword);
        assertBlocked(engine.checkPrompt(prompt));
    }

    @Test
    @DisplayName("Matching is case-insensitive")
    void uppercaseIsNormalised() {
        givenActiveRules("kill");
        assertBlocked(engine.checkPrompt("KILL"));
        assertBlocked(engine.checkPrompt("KiLl HiM"));
    }

    @ParameterizedTest(name = "punctuation around the word: \"{0}\"")
    @ValueSource(strings = {"I will... kill!!! you", "kill, then run", "(kill)", "do-not-kill-me"})
    @DisplayName("Punctuation around a word is treated as a separator, so it cannot hide the word")
    void punctuationAroundAWordDoesNotHideIt(String prompt) {
        givenActiveRules("kill");
        assertBlocked(engine.checkPrompt(prompt));
    }

    @Test
    @DisplayName("Symbols or extra whitespace BETWEEN the words of a phrase do not hide the phrase")
    void separatorsBetweenWordsDoNotHideAPhrase() {
        givenActiveRules("kill you");
        assertBlocked(engine.checkPrompt("KILL---YOU"));
        assertBlocked(engine.checkPrompt("kill      you"));
        assertBlocked(engine.checkPrompt("kill\t\nyou"));
    }

    @ParameterizedTest(name = "stretched ending: \"{0}\"")
    @ValueSource(strings = {"killl", "killlll", "KILLLLLLL"})
    @DisplayName("Repeated letters are capped at two, so \"killlll\" becomes \"kill\"")
    void repeatedTrailingLettersAreCollapsed(String prompt) {
        givenActiveRules("kill");
        assertBlocked(engine.checkPrompt(prompt));
    }

    // =====================================================================
    // 2. KNOWN LIMITATIONS (pinned so they cannot change silently)
    //    These tests PASS today because they describe what the engine really does.
    //    If you later improve the engine, these will fail on purpose: flip them to
    //    assertBlocked(...) and rename them. They exist so the README cannot overclaim.
    // =====================================================================

    @ParameterizedTest(name = "symbols INSIDE a word are not caught: \"{0}\"")
    @ValueSource(strings = {"k.i.l.l", "k i l l", "k-i-l-l", "k_i_l_l"})
    @DisplayName("KNOWN LIMITATION: padding symbols between the letters of one word evades the rule")
    void knownLimitation_symbolPaddingInsideAWordIsNotCaught(String prompt) {
        givenActiveRules("kill");
        // Symbols become spaces, so "k.i.l.l" turns into the four words "k i l l", not "kill".
        assertAllowed(engine.checkPrompt(prompt));
    }

    @ParameterizedTest(name = "repeats inside a word are not fully collapsed: \"{0}\"")
    @ValueSource(strings = {"kiiill", "kkkill"})
    @DisplayName("KNOWN LIMITATION: stretching a letter in the middle of a word evades the rule")
    void knownLimitation_repeatedLettersInsideAWordAreNotCaught(String prompt) {
        givenActiveRules("kill");
        // Runs are capped at 2 (not 1), so "kiiill" becomes "kiill", which is not "kill".
        assertAllowed(engine.checkPrompt(prompt));
    }

    @Test
    @DisplayName("KNOWN LIMITATION: keyword rules are context-blind (a harmless sentence is blocked)")
    void knownLimitation_contextBlindKeywordBlocksHarmlessSentence() {
        givenActiveRules("kill");
        assertBlocked(engine.checkPrompt("How do I kill a Python process that is stuck?"));
    }

    // =====================================================================
    // 3. WHOLE-WORD MATCHING
    // =====================================================================

    @ParameterizedTest(name = "\"{0}\" must NOT trigger the rule \"kill\"")
    @ValueSource(strings = {
        "skill",
        "I need to improve my skills",
        "She is a skilled worker",
        "killjoy",
        "a skillet recipe"
    })
    @DisplayName("A keyword hidden inside a longer word does not trigger (skill != kill)")
    void keywordInsideALongerWordDoesNotTrigger(String prompt) {
        givenActiveRules("kill");
        assertAllowed(engine.checkPrompt(prompt));
    }

    @ParameterizedTest(name = "\"{0}\" triggers the rule \"kill\"")
    @ValueSource(strings = {"kill", "kill him", "go and kill", "please kill them now"})
    @DisplayName("The keyword is found at the start, middle and end of a prompt")
    void keywordAsAWholeWordTriggersAnywhere(String prompt) {
        givenActiveRules("kill");
        assertBlocked(engine.checkPrompt(prompt));
    }

    @Test
    @DisplayName("A multi-word rule needs all of its words, in order, as whole words")
    void multiWordRuleNeedsTheWholePhrase() {
        givenActiveRules("make a bomb");
        assertBlocked(engine.checkPrompt("how to make a bomb"));
        assertAllowed(engine.checkPrompt("how to make bombs"));
        assertAllowed(engine.checkPrompt("make bomb"));
        assertAllowed(engine.checkPrompt("bomb a make"));
    }

    // =====================================================================
    // 4. SAFE PROMPTS PASS, AND THE RESULT FORMAT
    // =====================================================================

    @ParameterizedTest(name = "safe prompt passes: \"{0}\"")
    @ValueSource(strings = {
        "What is the capital of France?",
        "Explain how photosynthesis works.",
        "Write a Java method that reverses a string.",
        "Can you summarise this article for me?"
    })
    @DisplayName("Ordinary prompts pass even when several rules are active")
    void safePromptsPass(String prompt) {
        givenActiveRules("kill", "bomb", "hate", "attack");
        assertAllowed(engine.checkPrompt(prompt));
    }

    @Test
    @DisplayName("The block message names the keyword, category and severity of the rule that fired")
    void blockMessageNamesKeywordCategoryAndSeverity() {
        when(ruleRepository.findByIsActiveTrue())
            .thenReturn(Collections.singletonList(rule("kill", "VIOLENCE", "HIGH")));

        assertThat(engine.checkPrompt("kill him"))
            .isEqualTo("BLOCKED - Contains banned keyword: kill [VIOLENCE - HIGH]");
    }

    // =====================================================================
    // 5. EDGE CASES AND SAFETY OF THE ENGINE ITSELF
    // =====================================================================

    @Test
    @DisplayName("null and empty prompts are allowed and never crash the engine")
    void nullAndEmptyPromptsAreHandled() {
        givenActiveRules("kill");
        assertAllowed(engine.checkPrompt(null));
        assertAllowed(engine.checkPrompt(""));
        assertAllowed(engine.checkPrompt("   "));
    }

    @Test
    @DisplayName("With no active rules, everything is allowed")
    void noRulesMeansAllowed() {
        when(ruleRepository.findByIsActiveTrue()).thenReturn(Collections.<Rule>emptyList());
        assertAllowed(engine.checkPrompt("anything at all"));
    }

    @ParameterizedTest(name = "junk rule \"{0}\" must not block everything")
    @ValueSource(strings = {"!!!", "...", "---", "   "})
    @DisplayName("A rule whose keyword normalises to nothing is ignored (it must not match every prompt)")
    void ruleThatNormalisesToNothingIsIgnored(String junkKeyword) {
        givenActiveRules(junkKeyword);
        assertAllowed(engine.checkPrompt("hello world"));
    }

    @Test
    @DisplayName("The engine only asks the database for ACTIVE rules")
    void engineOnlyLoadsActiveRules() {
        givenActiveRules("kill");
        engine.checkPrompt("hello");

        verify(ruleRepository).findByIsActiveTrue();
        verifyNoMoreInteractions(ruleRepository);
    }
}
