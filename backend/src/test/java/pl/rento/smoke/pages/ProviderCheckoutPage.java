package pl.rento.smoke.pages;

import com.codeborne.selenide.SelenideDriver;
import com.codeborne.selenide.SelenideElement;

public record ProviderCheckoutPage(SelenideDriver browser) {
    public SelenideElement content() {
        return browser.$("body");
    }
}
