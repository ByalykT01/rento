package pl.rento.smoke.pages;

import com.codeborne.selenide.SelenideDriver;
import com.codeborne.selenide.SelenideElement;

import static com.codeborne.selenide.Condition.exactText;

public record ReservationPanel(SelenideDriver browser) {
    public SelenideElement root() {
        return browser.$("[aria-labelledby='estimate-heading']");
    }

    public SelenideElement quoteButton() {
        return root().$$("button").findBy(exactText("Get a price quote"));
    }

    public SelenideElement holdButton() {
        return root().$$("button").findBy(exactText("Hold dates for 10 minutes"));
    }

    public SelenideElement estimateButton() {
        return root().$$("button").findBy(exactText("Estimate stay"));
    }

    public SelenideElement checkoutLink() {
        return browser.$$("main a").findBy(exactText("Continue to checkout"));
    }

    public SelenideElement expiryTime() {
        return root().$("time");
    }

    public void requestQuote() {
        quoteButton().click();
    }

    public void holdDates() {
        holdButton().click();
    }

    public void estimateStay() {
        estimateButton().click();
    }

    public void checkAvailabilityAgain() {
        root().$$("button").findBy(exactText("Check availability again")).click();
    }

    public void signInToHoldDates() {
        root().$$("a").findBy(exactText("Sign in to hold dates")).click();
    }

    public void continueToCheckout() {
        checkoutLink().click();
    }
}
