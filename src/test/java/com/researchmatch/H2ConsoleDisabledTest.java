package com.researchmatch;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Regression test for issue #42: the H2 web console is an unrestricted SQL console with a blank {@code sa}
 * password, reachable through the application's own port. It must ship disabled and only be enabled by an
 * explicit opt-in profile.
 */
@SpringBootTest
@AutoConfigureMockMvc
class H2ConsoleDisabledTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private Environment environment;

    @Test
    void consoleIsOffByDefault() {
        assertThat(environment.getProperty("spring.h2.console.enabled", Boolean.class)).isFalse();
    }

    @Test
    void consoleUrlIsNotServed() throws Exception {
        mvc.perform(get("/h2-console")).andExpect(status().isNotFound());
        mvc.perform(get("/h2-console/")).andExpect(status().isNotFound());
    }
}
