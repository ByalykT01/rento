package pl.rento.smoke.pages;

import java.time.LocalDate;

import com.codeborne.selenide.SelenideDriver;
import com.codeborne.selenide.SelenideElement;

import static com.codeborne.selenide.Condition.exactText;

public record ListingPage(SelenideDriver browser) {
    public SelenideElement heading() {
        return browser.$("h1");
    }

    public SelenideElement body() {
        return browser.$("body");
    }

    public SelenideElement returnToDiscovery() {
        return browser.$("main a[href='/']");
    }

    public SelenideElement backToResults() {
        return browser.$$("main a").findBy(exactText("Back to search results"));
    }

    public ReservationPanel reservation() {
        return new ReservationPanel(browser);
    }

    public PhotoGallery gallery() {
        return new PhotoGallery(browser.$("[aria-label='Listing photos']"));
    }

    public void openStay(String listingId, LocalDate checkIn, LocalDate checkOut) {
        open("/listings/" + listingId + "?checkIn=" + checkIn + "&checkOut=" + checkOut);
    }

    public void open(String path) {
        browser.open(path);
    }
}
