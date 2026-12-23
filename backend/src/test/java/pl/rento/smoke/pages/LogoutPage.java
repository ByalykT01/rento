package pl.rento.smoke.pages;

import com.codeborne.selenide.SelenideDriver;

import static com.codeborne.selenide.Condition.exactText;
import static com.codeborne.selenide.Condition.visible;

public record LogoutPage(SelenideDriver browser) {
    public void signOut() {
        browser.open("/logout");
        browser.$("button[type=submit]").click();
        browser.$$("a").findBy(exactText("Sign in as a renter")).shouldBe(visible);
    }
}
