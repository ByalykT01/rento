package pl.rento.smoke;

import com.codeborne.selenide.SelenideDriver;
import com.codeborne.selenide.SelenideElement;

import static com.codeborne.selenide.Selectors.by;
import static com.codeborne.selenide.Selectors.byTagAndText;

record DiscoveryPage(SelenideDriver browser) {
    SelenideElement canvas() {
        return map().$("canvas");
    }

    SelenideElement attribution() {
        return map().$(byTagAndText("a", "OpenStreetMap contributors"));
    }

    SelenideElement pin(String title) {
        return map().$(by("aria-label", title));
    }

    private SelenideElement map() {
        return browser.$(by("aria-label", "Rental map"));
    }
}
