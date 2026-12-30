package pl.rento.smoke;

import java.util.UUID;

import org.openqa.selenium.WindowType;
import org.testng.annotations.Test;
import pl.rento.smoke.pages.OwnerListingsPage;
import pl.rento.smoke.steps.AuthenticationSteps;

import static com.codeborne.selenide.Condition.disappear;
import static com.codeborne.selenide.Condition.text;
import static com.codeborne.selenide.Condition.value;

public class OwnerDraftSmokeIT extends BrowserScenario {
    private final OwnerListingsPage portfolio = new OwnerListingsPage(browser);

    @Test(groups = "smoke")
    public void reviewingAStaleTitleEditPreservesTheRateSavedInAnotherTab() {
        String title = "Two-tab studio " + UUID.randomUUID();
        String renamed = "Renamed " + title;
        fixtures.draft(title, "Fictional 11, Warsaw");
        new AuthenticationSteps(browser).signIn(deployment.owner.username(), deployment.owner.password());
        var editor = portfolio.edit(title);
        editor.title().setValue(renamed);
        changeRateInAnotherTab(title);

        editor.reviewChanges();
        editor.nightlyRate().shouldHave(value("300"));
        editor.save();
        editor.root().should(disappear);
        browser.refresh();
        portfolio.listing(renamed).root().shouldHave(text("300.00"));
    }

    private void changeRateInAnotherTab(String title) {
        var driver = browser.getWebDriver();
        String original = driver.getWindowHandle();
        driver.switchTo().newWindow(WindowType.TAB);
        portfolio.open();
        var editor = portfolio.edit(title);
        editor.nightlyRate().setValue("300");
        editor.save();
        editor.root().should(disappear);
        driver.close();
        driver.switchTo().window(original);
    }
}
