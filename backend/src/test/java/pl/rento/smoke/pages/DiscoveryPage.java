package pl.rento.smoke.pages;

import com.codeborne.selenide.SelenideDriver;
import com.codeborne.selenide.SelenideElement;

import static com.codeborne.selenide.Condition.exactText;
import static com.codeborne.selenide.Selectors.by;
import static com.codeborne.selenide.Selectors.byTagAndText;

public record DiscoveryPage(SelenideDriver browser) {
    public SelenideElement canvas() {
        return map().$("canvas");
    }

    public SelenideElement attribution() {
        return map().$(byTagAndText("a", "OpenStreetMap contributors"));
    }

    public SelenideElement pin(String title) {
        return map().$(by("aria-label", title));
    }

    private SelenideElement map() {
        return browser.$(by("aria-label", "Rental map"));
    }

    public SelenideElement heading() {
        return browser.$("h1");
    }

    public SelenideElement results() {
        return browser.$("[aria-label='Rental results']");
    }

    public SelenideElement resultLink(String title) {
        return results().$$("a").findBy(exactText(title));
    }

    public SelenideElement cover(String title) {
        return resultLink(title).ancestor("li").$("img");
    }

    public SelenideElement zoomInButton() {
        return browser.$("button[aria-label='Zoom in']");
    }

    public SelenideElement overviewButton() {
        return browser.$$("button").findBy(exactText("City overview"));
    }

    public void loadMore() {
        browser.$$("button").findBy(exactText("Load more")).click();
    }

    public void showMap() {
        browser.$$("button").findBy(exactText("Show map")).click();
    }

    public void showList() {
        browser.$$("button").findBy(exactText("Show list")).click();
    }

    public RentalFilters filters() {
        return new RentalFilters(browser.$("form[aria-label='Rental filters']"));
    }

    public record RentalFilters(SelenideElement root) {
        public SelenideElement guests() {
            return root.$("input[name='minGuests']");
        }

        public SelenideElement budget() {
            return root.$("input[name='budget']");
        }

        public void search() {
            root.$("button[type='submit']").click();
        }
    }
}
