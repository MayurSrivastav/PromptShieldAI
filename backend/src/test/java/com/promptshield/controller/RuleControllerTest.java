package com.promptshield.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.promptshield.exception.GlobalExceptionHandler;
import com.promptshield.model.Rule;
import com.promptshield.repository.RuleRepository;
import com.promptshield.testsupport.Reflect;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

/** Admin-only rule changes: no password / wrong password must be rejected and must not touch the database. */
class RuleControllerTest {

    private static final String PASSWORD = "s3cret";
    private static final String NEW_RULE = "{\"keyword\":\"Bomb\",\"category\":\"violence\",\"severity\":\"high\"}";

    private RuleRepository repo;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        repo = mock(RuleRepository.class);
        RuleController controller = new RuleController();
        Reflect.set(controller, "ruleRepository", repo);
        Reflect.set(controller, "adminPassword", PASSWORD);

        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mvc = MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(new GlobalExceptionHandler())
            .setValidator(validator)
            .build();
    }

    // ---------- non-admin is rejected ----------

    @Test
    @DisplayName("Adding a rule with NO password header -> 401, nothing saved")
    void addWithoutPasswordIsRejected() throws Exception {
        mvc.perform(post("/api/rules").contentType(MediaType.APPLICATION_JSON).content(NEW_RULE))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.message").value("Unauthorized: admin password required"));
        verify(repo, never()).save(any());
    }

    @Test
    @DisplayName("Adding a rule with the WRONG password -> 401, nothing saved")
    void addWithWrongPasswordIsRejected() throws Exception {
        mvc.perform(post("/api/rules").header("X-Admin-Password", "nope")
                .contentType(MediaType.APPLICATION_JSON).content(NEW_RULE))
            .andExpect(status().isUnauthorized());
        verify(repo, never()).save(any());
    }

    @Test
    @DisplayName("Deleting a rule without the password -> 401, nothing deleted")
    void deleteWithoutPasswordIsRejected() throws Exception {
        mvc.perform(delete("/api/rules/1")).andExpect(status().isUnauthorized());
        verify(repo, never()).deleteById(any());
    }

    @Test
    @DisplayName("Toggling a rule without the password -> 401, nothing changed")
    void toggleWithoutPasswordIsRejected() throws Exception {
        mvc.perform(put("/api/rules/1/toggle")).andExpect(status().isUnauthorized());
        verify(repo, never()).save(any());
    }

    // ---------- admin works ----------

    @Test
    @DisplayName("Admin adds a rule: keyword lower-cased, category/severity upper-cased, active")
    void adminCanAddRuleAndInputIsNormalised() throws Exception {
        when(repo.save(any(Rule.class))).thenAnswer(inv -> inv.getArgument(0));

        mvc.perform(post("/api/rules").header("X-Admin-Password", PASSWORD)
                .contentType(MediaType.APPLICATION_JSON).content(NEW_RULE))
            .andExpect(status().isOk());

        ArgumentCaptor<Rule> saved = ArgumentCaptor.forClass(Rule.class);
        verify(repo).save(saved.capture());
        assertThat(saved.getValue().getKeyword()).isEqualTo("bomb");
        assertThat(saved.getValue().getCategory()).isEqualTo("VIOLENCE");
        assertThat(saved.getValue().getSeverity()).isEqualTo("HIGH");
        assertThat(saved.getValue().getIsActive()).isTrue();
    }

    @Test
    @DisplayName("Admin adding a rule with a missing field -> 400, nothing saved")
    void adminAddWithInvalidBodyIsRejected() throws Exception {
        mvc.perform(post("/api/rules").header("X-Admin-Password", PASSWORD)
                .contentType(MediaType.APPLICATION_JSON).content("{\"keyword\":\"\"}"))
            .andExpect(status().isBadRequest());
        verify(repo, never()).save(any());
    }

    @Test
    @DisplayName("Admin deletes an existing rule -> 200 and it is deleted")
    void adminCanDelete() throws Exception {
        when(repo.existsById(5L)).thenReturn(true);
        mvc.perform(delete("/api/rules/5").header("X-Admin-Password", PASSWORD)).andExpect(status().isOk());
        verify(repo).deleteById(5L);
    }

    @Test
    @DisplayName("Admin deletes a rule that does not exist -> 404")
    void deleteMissingRuleIs404() throws Exception {
        when(repo.existsById(9L)).thenReturn(false);
        mvc.perform(delete("/api/rules/9").header("X-Admin-Password", PASSWORD)).andExpect(status().isNotFound());
        verify(repo, never()).deleteById(any());
    }

    @Test
    @DisplayName("Admin toggles a rule: active -> inactive")
    void adminCanToggle() throws Exception {
        Rule r = new Rule();
        r.setIsActive(true);
        when(repo.findById(3L)).thenReturn(Optional.of(r));
        when(repo.save(any(Rule.class))).thenAnswer(inv -> inv.getArgument(0));

        mvc.perform(put("/api/rules/3/toggle").header("X-Admin-Password", PASSWORD))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.isActive").value(false));
    }

    @Test
    @DisplayName("Listing rules is public (no password needed)")
    void listingIsPublic() throws Exception {
        mvc.perform(get("/api/rules")).andExpect(status().isOk());
    }
}
