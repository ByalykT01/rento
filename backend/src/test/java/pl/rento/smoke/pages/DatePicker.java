package pl.rento.smoke.pages;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import com.codeborne.selenide.SelenideDriver;
import org.openqa.selenium.By;
import org.openqa.selenium.Keys;

import static com.codeborne.selenide.Condition.attribute;
import static com.codeborne.selenide.Condition.text;
import static com.codeborne.selenide.Condition.visible;

public record DatePicker(SelenideDriver browser) {
    public void chooseDate(String label, String field, LocalDate today, LocalDate date) {
        String input = browser.$$("label").findBy(text(label)).getAttribute("for");
        var picker = browser.$(By.id(input));
        picker.sendKeys(Keys.ENTER);
        picker.shouldHave(attribute("aria-expanded", "true"));
        // The previous calendar can remain visible during its closing animation.
        var calendar = browser.$(By.id(picker.getAttribute("aria-controls"))).shouldBe(visible);
        if (!YearMonth.from(today).equals(YearMonth.from(date))) {
            calendar.$("button[aria-label='Next month']").shouldBe(visible).sendKeys(Keys.ENTER);
        }
        String day = date.format(DateTimeFormatter.ofPattern("d MMMM uuuu", Locale.ENGLISH));
        calendar.$("button[aria-label='" + day + "']:not([data-outside])").shouldBe(visible).sendKeys(Keys.ENTER);
        browser.$("input[name='" + field + "']").shouldHave(attribute("value", date.toString()));
        picker.shouldHave(attribute("aria-expanded", "false"));
    }

}
