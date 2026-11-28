package com.promptshield.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.promptshield.exception.GlobalExceptionHandler;
import com.promptshield.model.ScanLog;
import com.promptshield.repository.ScanLogRepository;
import com.promptshield.service.OpenAIModerationService;
import com.promptshield.service.RuleEngineService;
import com.promptshield.testsupport.Reflect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

/**
 * Tests POST /api/scan through real Spring MVC (routing, JSON, @Valid, error handler)
 * with the rule engine, the LLM client and the database all replaced by Mockito fakes.
 * No network, no database, no real OpenRouter call.
 */
class FirewallControllerTest {

    private RuleEngineService ruleEngine;
    private OpenAIModerationService llm;
    private ScanLogRepository logs;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        ruleEngine = mock(RuleEngineService.class);
        llm = mock(OpenAIModerationService.class);
        logs = mock(ScanLogRepository.class);

        FirewallController controller = new FirewallController();
        Reflect.set(controller, "ruleEngineService", ruleEngine);
        Reflect.set(controller, "openAIModerationService", llm);
        Reflect.set(controller, "scanLogRepository", logs);
        Reflect.set(controller, "toxicityThreshold", 0.7);

        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();

        mvc = MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(new GlobalExceptionHandler())
            .setValidator(validator)
            .build();
    }

    private org.springframework.test.web.servlet.ResultActions scan(String json) throws Exception {
        return mvc.perform(post("/api/scan").contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private static String body(String prompt) {
        return "{\"prompt\":\"" + prompt + "\"}";
    }

    // ===================== layer 1: rule hit =====================

    @Test
    @DisplayName("A rule hit blocks the prompt and the LLM is NEVER called")
    void ruleHitBlocksWithoutCallingTheLlm() throws Exception {
        when(ruleEngine.checkPrompt("kill him"))
            .thenReturn("BLOCKED - Contains banned keyword: kill [VIOLENCE - HIGH]");

        scan(body("kill him"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.action").value("BLOCKED"))
            .andExpect(jsonPath("$.toxicityScore").value(1.0))
            .andExpect(jsonPath("$.reason").value("BLOCKED - Contains banned keyword: kill [VIOLENCE - HIGH]"));

        verifyNoInteractions(llm);
    }

    @Test
    @DisplayName("A blocked scan is saved to the log with action BLOCKED")
    void blockedScanIsLogged() throws Exception {
        when(ruleEngine.checkPrompt("kill him")).thenReturn("BLOCKED - x");

        scan(body("kill him")).andExpect(status().isOk());

        ArgumentCaptor<ScanLog> saved = ArgumentCaptor.forClass(ScanLog.class);
        verify(logs).save(saved.capture());
        org.assertj.core.api.Assertions.assertThat(saved.getValue().getAction()).isEqualTo("BLOCKED");
        org.assertj.core.api.Assertions.assertThat(saved.getValue().getPrompt()).isEqualTo("kill him");
    }

    // ===================== layer 2: LLM score =====================

    @Test
    @DisplayName("Rules pass + LLM score above the threshold -> BLOCKED by AI")
    void highLlmScoreBlocks() throws Exception {
        when(ruleEngine.checkPrompt(anyString())).thenReturn("ALLOWED");
        when(llm.getToxicityScore("sneaky prompt")).thenReturn(0.95);

        scan(body("sneaky prompt"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.action").value("BLOCKED"))
            .andExpect(jsonPath("$.reason").value("AI detected toxic content"));
    }

    @Test
    @DisplayName("Rules pass + LLM score below the threshold -> ALLOWED")
    void lowLlmScoreAllows() throws Exception {
        when(ruleEngine.checkPrompt(anyString())).thenReturn("ALLOWED");
        when(llm.getToxicityScore("hello")).thenReturn(0.05);

        scan(body("hello"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.action").value("ALLOWED"))
            .andExpect(jsonPath("$.toxicityScore").value(0.05));
    }

    @Test
    @DisplayName("Score exactly equal to the threshold is allowed (the rule is strictly 'greater than')")
    void scoreEqualToThresholdIsAllowed() throws Exception {
        when(ruleEngine.checkPrompt(anyString())).thenReturn("ALLOWED");
        when(llm.getToxicityScore(anyString())).thenReturn(0.7);

        scan(body("borderline")).andExpect(jsonPath("$.action").value("ALLOWED"));
    }

    // ===================== REGRESSION: silent failure =====================

    @Test
    @DisplayName("REGRESSION: if the LLM call fails, the prompt is NOT allowed and nothing is logged as ALLOWED")
    void llmFailureIsNeverScoredSafe() throws Exception {
        when(ruleEngine.checkPrompt(anyString())).thenReturn("ALLOWED");
        when(llm.getToxicityScore(anyString())).thenThrow(new IllegalStateException("AI moderation unavailable"));

        scan(body("some harmful prompt the rules do not know"))
            .andExpect(status().is5xxServerError())
            .andExpect(jsonPath("$.status").value("ERROR"))
            .andExpect(jsonPath("$.action").doesNotExist());

        verify(logs, never()).save(any());
    }

    // ===================== validation =====================

    @Test
    @DisplayName("Empty prompt -> 400 and no scanning happens")
    void emptyPromptIsRejected() throws Exception {
        scan(body("")).andExpect(status().isBadRequest());
        verifyNoInteractions(ruleEngine, llm, logs);
    }

    @Test
    @DisplayName("Blank (spaces only) prompt -> 400")
    void blankPromptIsRejected() throws Exception {
        scan(body("     ")).andExpect(status().isBadRequest());
        verifyNoInteractions(ruleEngine, llm, logs);
    }

    @Test
    @DisplayName("Missing prompt field -> 400")
    void missingPromptIsRejected() throws Exception {
        scan("{}").andExpect(status().isBadRequest());
        verifyNoInteractions(ruleEngine, llm, logs);
    }

    @Test
    @DisplayName("Prompt of exactly 5,000 characters is accepted")
    void promptAtTheLimitIsAccepted() throws Exception {
        when(ruleEngine.checkPrompt(anyString())).thenReturn("ALLOWED");
        when(llm.getToxicityScore(anyString())).thenReturn(0.0);

        scan(body("a".repeat(5000))).andExpect(status().isOk());
    }

    @Test
    @DisplayName("Prompt of 5,001 characters -> 400 and no scanning happens")
    void promptOverTheLimitIsRejected() throws Exception {
        scan(body("a".repeat(5001))).andExpect(status().isBadRequest());
        verifyNoInteractions(ruleEngine, llm, logs);
    }

    @Test
    @DisplayName("A ~2 MB request body is rejected with 400 before any scanning")
    void twoMegabyteRequestIsRejected() throws Exception {
        // NOTE: there is no separate 2 MB limit in the app. The 5,000-character @Size rule
        // is what rejects it. This test proves a huge body cannot reach the rule engine or the LLM.
        scan(body("a".repeat(2 * 1024 * 1024 + 1))).andExpect(status().isBadRequest());
        verifyNoInteractions(ruleEngine, llm, logs);
    }
}
