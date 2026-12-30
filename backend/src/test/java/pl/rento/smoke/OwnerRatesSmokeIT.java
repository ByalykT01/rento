package pl.rento.smoke;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import org.testng.annotations.Test;
import pl.rento.smoke.pages.ListingPage;
import pl.rento.smoke.pages.OwnerListingsPage;
import pl.rento.smoke.steps.AuthenticationSteps;

import static com.codeborne.selenide.Condition.text;

public class OwnerRatesSmokeIT extends BrowserScenario {
    @Test(groups = "smoke")
    public void publishedRateAppliesToItsNightsUntilRemoved() {
        var arrival = LocalDate.now(ZoneId.of("Europe/Warsaw")).plusWeeks(1);
        var departure = arrival.plusDays(2);
        String title = "Winter lodge " + UUID.randomUUID();
        String id = fixtures.publishedMapPin(title, 2, 250);
        var owner = new OwnerListingsPage(browser);
        var listing = new ListingPage(browser);

        new AuthenticationSteps(browser).signIn(deployment.owner.username(), deployment.owner.password());
        owner.listing(title).manageRates().addRate(arrival.plusDays(1), departure, "350.25");
        listing.openStay(id, arrival, departure);
        listing.reservation().requestQuote();
        listing.reservation().root().shouldHave(text("Quoted total"), text("600.25"));

        owner.open();
        owner.listing(title).manageRates().removeRate(arrival.plusDays(1));
        listing.openStay(id, arrival, departure);
        listing.reservation().root().shouldHave(text("500.00"));
    }
}
