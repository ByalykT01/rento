package pl.rento.owner;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = OwnerSessionController.class, properties = {
        "RENTO_OWNER_USERNAME=owner-test",
        "RENTO_OWNER_PASSWORD=owner-test-password"
})
@ActiveProfiles("local-owner")
@Import(OwnerSecurity.class)
class OwnerSecurityTest {
    @Autowired
    MockMvc mvc;

    @Test
    void signInPageIsAvailableWhileOwnerApiReturnsUnauthorized() throws Exception {
        mvc.perform(get("/login"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("name=\"_csrf\"")));

        mvc.perform(get("/api/owner/session"))
                .andExpect(status().isUnauthorized())
                .andExpect(result -> assertNull(result.getRequest().getSession(false)));
    }
}
