package com.promptshield.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.promptshield.exception.GlobalExceptionHandler;
import com.promptshield.testsupport.Reflect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

/** The admin-password check used by the Rules page. */
class AuthControllerTest {

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        AuthController controller = new AuthController();
        Reflect.set(controller, "adminPassword", "s3cret");
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mvc = MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(new GlobalExceptionHandler())
            .setValidator(validator)
            .build();
    }

    private org.springframework.test.web.servlet.ResultActions verify(String pw) throws Exception {
        return mvc.perform(post("/api/auth/verify").contentType(MediaType.APPLICATION_JSON)
            .content("{\"password\":\"" + pw + "\"}"));
    }

    @Test
    @DisplayName("Correct password -> 200 success")
    void correctPassword() throws Exception {
        verify("s3cret").andExpect(status().isOk()).andExpect(jsonPath("$.success").value(true));
    }

    @Test
    @DisplayName("Wrong password -> 401 success=false")
    void wrongPassword() throws Exception {
        verify("wrong1").andExpect(status().isUnauthorized()).andExpect(jsonPath("$.success").value(false));
    }

    @Test
    @DisplayName("Empty password -> 400")
    void emptyPassword() throws Exception {
        verify("").andExpect(status().isBadRequest());
    }
}
