package pl.rento.smoke;

import com.codeborne.selenide.SelenideDriver;
import com.codeborne.selenide.SelenideElement;
import pl.rento.smoke.SmokeDeployment.DemoAccount;

import static com.codeborne.selenide.Condition.exactText;
import static com.codeborne.selenide.Condition.text;

record RenterPages(SelenideDriver browser) {
    void signIn(DemoAccount renter) {
        browser.open("/login");
        browser.$("#username").setValue(renter.username());
        browser.$("#password").setValue(renter.password());
        browser.$("button[type=submit]").click();
        browser.$("header").shouldHave(text("Signed in as " + renter.username()));
    }

    SelenideElement listingHeading() {
        return browser.$("h1");
    }

    SelenideElement quoteButton() {
        return browser.$$("button").findBy(exactText("Get a price quote"));
    }

    SelenideElement holdButton() {
        return browser.$$("button").findBy(exactText("Hold dates for 10 minutes"));
    }

    SelenideElement payButton(String listingPath) {
        return browser.$("li:has(a[href^='" + listingPath + "?'])")
                .$$("button").findBy(exactText("Pay with demo funds"));
    }

    BookingCard booking(String title) {
        return new BookingCard(browser.$$("section[aria-live] li").findBy(text(title)));
    }

    record BookingCard(SelenideElement row) {
        SelenideElement button(String label) {
            return row.$$("button").findBy(exactText(label));
        }
    }
}
