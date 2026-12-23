package pl.rento.smoke.steps;

import com.codeborne.selenide.SelenideDriver;
import pl.rento.smoke.pages.LoginPage;
import pl.rento.smoke.pages.NavigationHeader;

import static com.codeborne.selenide.Condition.text;

public record AuthenticationSteps(SelenideDriver browser) {
    public void signIn(String username, String password) {
        var login = new LoginPage(browser);
        login.open();
        login.submitCredentials(username, password);
        new NavigationHeader(browser).root().shouldHave(text("Signed in as " + username));
    }
}
