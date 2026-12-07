package pl.rento.owner;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.testng.AbstractTestNGSpringContextTests;
import org.springframework.test.web.servlet.MockMvc;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import pl.rento.booking.RenterSessionController;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {OwnerSessionController.class, RenterSessionController.class}, properties = {
        "RENTO_OWNER_USERNAME=" + OwnerSecurityTest.OWNER_USERNAME,
        "RENTO_OWNER_PASSWORD=" + OwnerSecurityTest.OWNER_PASSWORD,
        "RENTO_RENTER_USERNAME=" + OwnerSecurityTest.RENTER_USERNAME,
        "RENTO_RENTER_PASSWORD=" + OwnerSecurityTest.RENTER_PASSWORD
})
@ActiveProfiles({"local-owner", "local-renter"})
@Import(OwnerSecurity.class)
public class OwnerSecurityTest extends AbstractTestNGSpringContextTests {
    static final String OWNER_USERNAME = "owner-test";
    static final String OWNER_PASSWORD = "owner-test-password";
    static final String RENTER_USERNAME = "renter-test";
    static final String RENTER_PASSWORD = "renter-test-password";

    @Autowired
    MockMvc mvc;

    @Test(groups = {"integration", "regression"})
    public void signInPageIncludesCsrfToken() throws Exception {
        mvc.perform(get("/login"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("name=\"_csrf\"")));
    }

    @DataProvider
    public String[] sessionEndpoints() {
        return new String[]{"/api/owner/session", "/api/renter/session"};
    }

    @Test(groups = {"integration", "regression"}, dataProvider = "sessionEndpoints")
    public void anonymousRequestDoesNotCreateSession(String endpoint) throws Exception {
        mvc.perform(get(endpoint))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(result -> assertThat(result.getRequest().getSession(false)).isNull());
    }

    @Test(groups = {"integration", "regression"})
    public void ownerCanSignIn() throws Exception {
        var login = mvc.perform(post("/login").with(csrf())
                        .param("username", OWNER_USERNAME).param("password", OWNER_PASSWORD))
                .andExpect(redirectedUrl("/owner")).andReturn();
        var session = (MockHttpSession) login.getRequest().getSession(false);
        assertThat(session).isNotNull();

        mvc.perform(get("/api/owner/session").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value(OWNER_USERNAME));
    }

    @Test(groups = {"integration", "regression"})
    public void renterCanSignIn() throws Exception {
        var login = mvc.perform(post("/login").with(csrf())
                        .param("username", RENTER_USERNAME).param("password", RENTER_PASSWORD))
                .andExpect(redirectedUrl("/")).andReturn();
        var session = (MockHttpSession) login.getRequest().getSession(false);
        assertThat(session).isNotNull();

        mvc.perform(get("/api/renter/session").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value(RENTER_USERNAME));
    }

    @Test(groups = {"integration", "regression"})
    public void incorrectPasswordIsRejected() throws Exception {
        mvc.perform(post("/login").with(csrf())
                        .param("username", OWNER_USERNAME).param("password", "wrong-password"))
                .andExpect(redirectedUrl("/login?error"));
    }

    @Test(groups = {"integration", "regression"})
    public void renterLogoutInvalidatesSession() throws Exception {
        var login = mvc.perform(post("/login").with(csrf())
                        .param("username", RENTER_USERNAME).param("password", RENTER_PASSWORD))
                .andExpect(redirectedUrl("/")).andReturn();
        var session = (MockHttpSession) login.getRequest().getSession(false);
        assertThat(session).isNotNull();

        mvc.perform(post("/logout").session(session).with(csrf())).andExpect(redirectedUrl("/"));

        assertThat(session.isInvalid()).isTrue();
    }

    @Test(groups = {"integration", "regression"})
    public void loginRequiresCsrfToken() throws Exception {
        mvc.perform(post("/login").param("username", OWNER_USERNAME).param("password", OWNER_PASSWORD))
                .andExpect(status().isForbidden());
    }

    @Test(groups = {"integration", "regression"})
    public void ownerCannotReadRenterSession() throws Exception {
        mvc.perform(get("/api/renter/session").with(user(OWNER_USERNAME).roles("OWNER")))
                .andExpect(status().isForbidden());
    }

    @Test(groups = {"integration", "regression"})
    public void renterCannotReadOwnerSession() throws Exception {
        mvc.perform(get("/api/owner/session").with(user(RENTER_USERNAME).roles("RENTER")))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(403));
    }
}
