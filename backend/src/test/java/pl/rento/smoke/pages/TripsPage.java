package pl.rento.smoke.pages;

import com.codeborne.selenide.SelenideDriver;
import com.codeborne.selenide.SelenideElement;

import static com.codeborne.selenide.Condition.exactText;
import static com.codeborne.selenide.Condition.text;

public record TripsPage(SelenideDriver browser) {
    public SelenideElement heading() {
        return browser.$("h1");
    }

    public SelenideElement selectedReservationHeading() {
        return browser.$("h2");
    }

    public SelenideElement body() {
        return browser.$("body");
    }

    public SelenideElement content() {
        return browser.$("main");
    }

    public SelenideElement signInLink() {
        return content().$("a[href='/login']");
    }

    public SelenideElement bookings() {
        return browser.$("section[aria-live]");
    }

    public BookingCard booking(String title) {
        return new BookingCard(bookings().$$("li").findBy(text(title)));
    }

    public HoldCard reservation(String listingPath) {
        return new HoldCard(browser.$("li:has(a[href^='" + listingPath + "?'])"));
    }

    public SelenideElement startCheckoutButton() {
        return browser.$$("button").findBy(exactText("Start checkout"));
    }

    public SelenideElement continueToPaymentLink() {
        return browser.$$("a").findBy(exactText("Continue to payment"));
    }

    public void startCheckout() {
        startCheckoutButton().click();
    }

    public void continueToPayment() {
        continueToPaymentLink().click();
    }

    public void refreshTrips() {
        browser.$$("button").findBy(exactText("Refresh trips")).click();
    }

    public CancellationDialog cancellationDialog() {
        return new CancellationDialog(browser.$("[role='dialog']"));
    }

    public record HoldCard(SelenideElement root) {
        public SelenideElement payButton() {
            return root.$$("button").findBy(exactText("Pay with demo funds"));
        }

        public SelenideElement expiryTime() {
            return root.$("time");
        }

        public void payWithDemoFunds() {
            payButton().click();
        }
    }

    public record BookingCard(SelenideElement root) {
        public SelenideElement showAddressButton() {
            return button("Show address");
        }

        public SelenideElement hideAddressButton() {
            return button("Hide address");
        }

        public void showAddress() {
            showAddressButton().click();
        }

        public void hideAddress() {
            hideAddressButton().click();
        }

        public void cancelBooking() {
            button("Cancel booking").click();
        }

        private SelenideElement button(String label) {
            return root.$$("button").findBy(exactText(label));
        }
    }

    public record CancellationDialog(SelenideElement root) {
        public void keepBooking() {
            root.$$("button").findBy(exactText("Keep booking")).click();
        }

        public void confirmCancellation() {
            root.$$("button").findBy(exactText("Confirm cancellation")).click();
        }
    }
}
