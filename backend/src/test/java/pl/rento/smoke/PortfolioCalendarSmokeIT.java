package pl.rento.smoke;

import java.time.YearMonth;
import java.time.ZoneId;
import java.util.UUID;

import org.testng.annotations.Test;
import pl.rento.smoke.pages.OwnerListingsPage;
import pl.rento.smoke.steps.AuthenticationSteps;

import static com.codeborne.selenide.Condition.text;
import static org.assertj.core.api.Assertions.assertThat;

public class PortfolioCalendarSmokeIT extends BrowserScenario {
    @Test(groups = "smoke")
    public void nextMonthRetainsCrossingBlocksAndShowsTemporaryClaimsAfterReload() {
        var next = YearMonth.now(ZoneId.of("Europe/Warsaw")).plusMonths(1);
        String title = "Garden house " + UUID.randomUUID();
        String id = fixtures.publishedMapPin(title);
        fixtures.blockDates(id, next.atDay(1).minusDays(1), next.atDay(2));
        fixtures.holdStay(deployment.signIn(deployment.renter), id, next.atDay(2), next.atDay(4));

        new AuthenticationSteps(browser).signIn(deployment.owner.username(), deployment.owner.password());
        var calendar = new OwnerListingsPage(browser).calendar();
        calendar.listing(title).shouldHave(text("Manual block")).shouldNotHave(text("Temporarily unavailable"));
        calendar.nextMonth();
        calendar.listing(title).shouldHave(text("Temporarily unavailable"));
        assertThat(browser.getWebDriver().getCurrentUrl()).contains("month=" + next);
        browser.refresh();
        calendar.listing(title).shouldHave(text("Manual block"), text("Temporarily unavailable"));
    }
}
