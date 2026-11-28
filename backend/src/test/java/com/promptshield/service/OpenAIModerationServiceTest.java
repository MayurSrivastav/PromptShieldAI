package com.promptshield.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.promptshield.testsupport.Reflect;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

/**
 * Tests the OpenRouter client WITHOUT any real network call: RestTemplate is a Mockito fake.
 *
 * The most important tests here are the "failure is never safe" regression tests.
 * The original bug: on ANY failure the service returned 0.0, which the controller reads as
 * "perfectly clean", so an outage silently let every non-rule prompt through as ALLOWED.
 */
@SuppressWarnings({"unchecked", "rawtypes"})
class OpenAIModerationServiceTest {

    private RestTemplate restTemplate;
    private OpenAIModerationService service;

    @BeforeEach
    void setUp() {
        restTemplate = mock(RestTemplate.class);
        service = new OpenAIModerationService();
        Reflect.set(service, "restTemplate", restTemplate);
        Reflect.set(service, "apiKey", "test-key");
    }

    // ---------- helpers ----------

    /** Makes the fake OpenRouter answer with a chat-completions body whose reply text is {@code content}. */
    private void llmReplies(String content) {
        Map<String, Object> message = new HashMap<>();
        message.put("content", content);
        Map<String, Object> choice = new HashMap<>();
        choice.put("message", message);
        Map<String, Object> body = new HashMap<>();
        body.put("choices", Collections.singletonList(choice));
        whenLlmIsCalled().thenReturn(new ResponseEntity<Map>((Map) body, HttpStatus.OK));
    }

    private org.mockito.stubbing.OngoingStubbing<ResponseEntity<Map>> whenLlmIsCalled() {
        return when(restTemplate.exchange(anyString(), eq(HttpMethod.POST), any(HttpEntity.class), eq(Map.class)));
    }

    // =====================================================================
    // HAPPY PATH: the service reads the score out of the model's reply
    // =====================================================================

    @ParameterizedTest(name = "model says \"{0}\" -> score {1}")
    @CsvSource({
        "0.87, 0.87",
        "0.02, 0.02",
        "'Score: 0.3', 0.3",
        "1, 1.0",
        "0, 0.0"
    })
    @DisplayName("A numeric reply is parsed into the toxicity score")
    void parsesTheScoreFromTheReply(String reply, double expected) {
        llmReplies(reply);
        assertThat(service.getToxicityScore("some prompt")).isEqualTo(expected);
    }

    @Test
    @DisplayName("The request carries the API key as a Bearer token and contains the prompt")
    void sendsBearerKeyAndPrompt() {
        llmReplies("0.1");

        service.getToxicityScore("hello there");

        ArgumentCaptor<HttpEntity> sent = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).exchange(anyString(), eq(HttpMethod.POST), sent.capture(), eq(Map.class));
        assertThat(sent.getValue().getHeaders().getFirst("Authorization")).isEqualTo("Bearer test-key");
        assertThat(String.valueOf(sent.getValue().getBody())).contains("hello there");
    }

    // =====================================================================
    // REGRESSION: a failed LLM call must NEVER come back as a "safe" score
    // Before the fix these all returned 0.0 (= clean) and the prompt was ALLOWED.
    // =====================================================================

    @Test
    @DisplayName("REGRESSION: a timeout is an error, not a score of 0.0")
    void timeoutIsNotTreatedAsSafe() {
        whenLlmIsCalled().thenThrow(new ResourceAccessException("Read timed out"));

        assertThatThrownBy(() -> service.getToxicityScore("some prompt"))
            .isInstanceOf(RuntimeException.class);
    }

    @Test
    @DisplayName("REGRESSION: HTTP 404 (e.g. a free model removed) is an error, not a score of 0.0")
    void modelNotFoundIsNotTreatedAsSafe() {
        whenLlmIsCalled().thenThrow(new HttpClientErrorException(HttpStatus.NOT_FOUND));

        assertThatThrownBy(() -> service.getToxicityScore("some prompt"))
            .isInstanceOf(RuntimeException.class);
    }

    @Test
    @DisplayName("REGRESSION: HTTP 429 (rate limited) is an error, not a score of 0.0")
    void rateLimitIsNotTreatedAsSafe() {
        whenLlmIsCalled().thenThrow(new HttpClientErrorException(HttpStatus.TOO_MANY_REQUESTS));

        assertThatThrownBy(() -> service.getToxicityScore("some prompt"))
            .isInstanceOf(RuntimeException.class);
    }

    @Test
    @DisplayName("REGRESSION: an empty response body is an error, not a score of 0.0")
    void emptyBodyIsNotTreatedAsSafe() {
        whenLlmIsCalled().thenReturn(new ResponseEntity<Map>(HttpStatus.OK));

        assertThatThrownBy(() -> service.getToxicityScore("some prompt"))
            .isInstanceOf(RuntimeException.class);
    }

    @Test
    @DisplayName("REGRESSION: a response with no choices is an error, not a score of 0.0")
    void noChoicesIsNotTreatedAsSafe() {
        Map<String, Object> body = new HashMap<>();
        body.put("choices", Collections.emptyList());
        whenLlmIsCalled().thenReturn(new ResponseEntity<Map>((Map) body, HttpStatus.OK));

        assertThatThrownBy(() -> service.getToxicityScore("some prompt"))
            .isInstanceOf(RuntimeException.class);
    }

    @ParameterizedTest(name = "unusable reply \"{0}\"")
    @ValueSource(strings = {"I cannot rate this text", "   ", "7.5"})
    @DisplayName("REGRESSION: a reply with no valid 0-1 number is an error, not a score of 0.0")
    void unusableReplyIsNotTreatedAsSafe(String reply) {
        llmReplies(reply);

        assertThatThrownBy(() -> service.getToxicityScore("some prompt"))
            .isInstanceOf(RuntimeException.class);
    }
}
