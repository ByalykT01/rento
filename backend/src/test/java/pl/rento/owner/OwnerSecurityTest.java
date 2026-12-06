package pl.rento.owner;

import pl.rento.booking.RenterSessionController;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.web.csrf.CsrfToken;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {OwnerSessionController.class, RenterSessionController.class}, properties = {
        "RENTO_OWNER_USERNAME=owner-test",
        "RENTO_OWNER_PASSWORD=owner-test-password",
        "RENTO_RENTER_USERNAME=renter-test",
        "RENTO_RENTER_PASSWORD=renter-test-password"
})
@ActiveProfiles({"local-owner", "local-renter"})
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
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(result -> assertNull(result.getRequest().getSession(false)));
    }

    @Test
    void renterAndOwnerSessionsHaveSeparatePermissions() throws Exception {
        mvc.perform(get("/api/renter/session"))
                .andExpect(status().isUnauthorized())
                .andExpect(result -> assertNull(result.getRequest().getSession(false)));

        var renter = signIn("renter-test", "/");
        mvc.perform(get("/api/renter/session").session(renter))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("renter-test"));
        mvc.perform(get("/api/owner/session").session(renter))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(403));

        mvc.perform(post("/api/renter/holds").session(renter))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(403));

        var owner = signIn("owner-test", "/owner");
        mvc.perform(get("/api/owner/session").session(owner)).andExpect(status().isOk());
        mvc.perform(get("/api/renter/session").session(owner)).andExpect(status().isForbidden());
    }

    private MockHttpSession signIn(String username, String destination) throws Exception {
        var request = mvc.perform(get("/login")).andReturn().getRequest();
        var csrf = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
        var session = (MockHttpSession) request.getSession(false);
        var login = mvc.perform(post("/login").session(session)
                        .param(csrf.getParameterName(), csrf.getToken())
                        .param("username", username).param("password", username + "-password"))
                .andExpect(redirectedUrl(destination)).andReturn();
        return (MockHttpSession) login.getRequest().getSession(false);
    }
}
