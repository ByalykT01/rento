package pl.rento.smoke;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.openqa.selenium.WindowType;
import org.openqa.selenium.bidi.module.Network;
import org.testng.annotations.Test;
import pl.rento.smoke.pages.DiscoveryPage;
import pl.rento.smoke.pages.ListingPage;
import pl.rento.smoke.pages.LogoutPage;
import pl.rento.smoke.pages.MessagesPage;
import pl.rento.smoke.pages.NavigationHeader;
import pl.rento.smoke.pages.TripsPage;
import pl.rento.smoke.steps.AuthenticationSteps;

import static com.codeborne.selenide.Condition.exactText;
import static com.codeborne.selenide.Condition.exist;
import static com.codeborne.selenide.Condition.text;
import static com.codeborne.selenide.Condition.visible;
import static org.assertj.core.api.Assertions.assertThat;
import static pl.rento.smoke.SmokeDeployment.BASE_URL;

public class BrowserSmokeIT extends BrowserScenario {
    private static final String WARSAW_MAP = "/maps/warsaw.geojson";

    private final AuthenticationSteps authentication = new AuthenticationSteps(browser);
    private final LogoutPage logout = new LogoutPage(browser);
    private final NavigationHeader header = new NavigationHeader(browser);
    private final ListingPage listingPage = new ListingPage(browser);
    private final TripsPage trips = new TripsPage(browser);
    private final MessagesPage messagesPage = new MessagesPage(browser);

    @Test(groups = "smoke")
    public void tripsSurviveReloadAndHistoryButNotLogout() {
        authentication.signIn(deployment.renter.username(), deployment.renter.password());
        header.openTrips();
        trips.heading().shouldHave(exactText("Trips"));
        browser.refresh();
        trips.heading().shouldHave(exactText("Trips"));
        header.openMessages();
        messagesPage.heading().shouldHave(exactText("Messages"));
        browser.back();
        trips.heading().shouldHave(exactText("Trips"));
        var driver = browser.getWebDriver();
        String tripsTab = driver.getWindowHandle();
        driver.switchTo().newWindow(WindowType.TAB);
        logout.signOut();
        driver.switchTo().window(tripsTab);
        trips.signInLink().shouldBe(visible);
        trips.body().shouldNotHave(text(deployment.renter.username()));
        trips.bookings().shouldNot(exist);
    }

    @Test(groups = "smoke")
    public void mapLoadsBundledWarsawDataAndOpensListing() throws Exception {
        String title = "Isolated map pin " + UUID.randomUUID();
        fixtures.publishedMapPin(title);
        try (var network = new Network(browser.getAndCheckWebDriver())) {
            var mapStatus = new CompletableFuture<Integer>();
            network.onResponseCompleted(event -> {
                if (event.getResponseData().getUrl().equals(BASE_URL + WARSAW_MAP)) {
                    mapStatus.complete(event.getResponseData().getStatus());
                }
            });

            browser.open("/");
            var discovery = new DiscoveryPage(browser);
            discovery.canvas().shouldBe(visible);
            assertThat(mapStatus.get(10, TimeUnit.SECONDS)).as("Browser response for %s", WARSAW_MAP).isEqualTo(200);
            discovery.attribution().shouldBe(visible);

            discovery.pin(title).click();
            listingPage.heading().shouldHave(exactText(title));
        }
    }
}
