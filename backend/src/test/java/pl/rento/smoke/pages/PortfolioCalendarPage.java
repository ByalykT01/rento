package pl.rento.smoke.pages;

import com.codeborne.selenide.SelenideDriver;
import com.codeborne.selenide.SelenideElement;

import static com.codeborne.selenide.Condition.exactText;
import static com.codeborne.selenide.Condition.text;

public record PortfolioCalendarPage(SelenideDriver browser) {
    public SelenideElement listing(String title) {
        return browser.$$(".month-list > li").findBy(text(title));
    }

    public void nextMonth() {
        browser.$$("[aria-label='Calendar month'] button").findBy(exactText("Next")).click();
    }
}
