package pl.rento.smoke.pages;

import com.codeborne.selenide.SelenideDriver;
import com.codeborne.selenide.SelenideElement;

public record NavigationHeader(SelenideDriver browser) {
    public SelenideElement root() {
        return browser.$("header");
    }

    public boolean isAbove(SelenideElement heading) {
        return browser.executeJavaScript("""
                return arguments[0].getBoundingClientRect().bottom
                    <= arguments[1].getBoundingClientRect().top;
                """, root(), heading);
    }

    public void openTrips() {
        root().$("a[href='/trips']").click();
    }

    public void openMessages() {
        root().$("a[href='/messages']").click();
    }
}
