package pl.rento.smoke.pages;

import com.codeborne.selenide.SelenideDriver;
import com.codeborne.selenide.SelenideElement;

public record LoginPage(SelenideDriver browser) {
    public void open() {
        browser.open("/login");
    }

    public void submitCredentials(String username, String password) {
        usernameField().setValue(username);
        passwordField().setValue(password);
        submitButton().click();
    }

    private SelenideElement usernameField() {
        return browser.$("#username");
    }

    private SelenideElement passwordField() {
        return browser.$("#password");
    }

    private SelenideElement submitButton() {
        return browser.$("button[type=submit]");
    }
}
