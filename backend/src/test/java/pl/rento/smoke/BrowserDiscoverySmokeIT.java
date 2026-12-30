package pl.rento.smoke;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import com.codeborne.selenide.SelenideDriver;
import org.openqa.selenium.Keys;
import org.openqa.selenium.bidi.module.Network;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.interactions.Actions;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.Test;
import pl.rento.smoke.framework.BrowserConfiguration;
import pl.rento.smoke.pages.DiscoveryPage;
import pl.rento.smoke.pages.ListingPage;
import pl.rento.smoke.pages.LoginPage;
import pl.rento.smoke.pages.NavigationHeader;
import pl.rento.smoke.pages.TripsPage;
import pl.rento.smoke.steps.AuthenticationSteps;
import pl.rento.smoke.steps.ReservationSteps;

import static com.codeborne.selenide.Condition.attribute;
import static com.codeborne.selenide.Condition.exactText;
import static com.codeborne.selenide.Condition.exist;
import static com.codeborne.selenide.Condition.text;
import static com.codeborne.selenide.Condition.value;
import static com.codeborne.selenide.Condition.visible;
import static org.assertj.core.api.Assertions.assertThat;
import static pl.rento.smoke.SmokeDeployment.BASE_URL;

public class BrowserDiscoverySmokeIT {
    private SelenideDriver browser;
    private DiscoveryPage discovery;
    private BrowserFixtures fixtures;

    @AfterMethod(alwaysRun = true)
    public void closeBrowser() {
        try {
            if (browser != null) browser.close();
        } finally {
            if (fixtures != null) {
                fixtures.close();
                fixtures = null;
            }
        }
    }

    @Test(groups = "smoke")
    public void obsoleteMapSearchCannotReplaceTheLatestPinsOrCards() {
        startBrowser(true);
        browser.open("/");
        var zoom = discovery.zoomInButton().shouldBe(visible);
        discovery.resultLink("Riverside apartment").shouldBe(visible);

        try (var searches = new ListingSearchStub(browser)) {
            searches.delayNextViewport();
            zoom.click();
            searches.awaitRequest("First zoom search");
            zoom.click();
            discovery.pin("Latest viewport listing").shouldBe(visible);
            discovery.resultLink("Latest viewport listing").shouldBe(visible);

            searches.release("Obsolete viewport listing");
            discovery.pin("Latest viewport listing").shouldBe(visible);
            discovery.resultLink("Latest viewport listing").shouldBe(visible);
            discovery.pin("Obsolete viewport listing").shouldNot(exist);
            discovery.resultLink("Obsolete viewport listing").shouldNot(exist);
        }
    }

    @Test(groups = "smoke")
    public void applyingDatesReplacesTheCityOverview() throws Exception {
        startBrowser(true);
        var tileStatus = new CompletableFuture<Integer>();
        try (var network = new Network(browser.getAndCheckWebDriver())) {
            network.onResponseCompleted(event -> {
                if (event.getResponseData().getUrl().startsWith(BASE_URL + "/api/overview/")) {
                    tileStatus.complete(event.getResponseData().getStatus());
                }
            });
            browser.open("/");
            var overview = discovery.overviewButton();
            overview.click();
            assertThat(tileStatus.get(10, TimeUnit.SECONDS)).isEqualTo(200);
            discovery.results().shouldHave(text("Select a cluster or search dates"));
            discovery.pin("Riverside apartment").shouldNot(exist);
            searchOneNightStay();
            overview.shouldNot(exist);
            var results = discovery.results().shouldHave(text("Rentals in this area"));
            results.shouldHave(text("for 1 night"));
        }
    }

    @Test(groups = "smoke")
    public void returningFromAListingRestoresTheDatedViewport() {
        startBrowser(true);
        browser.open("/");
        discovery.zoomInButton().shouldBe(visible).click();
        searchOneNightStay();
        var link = discovery.resultLink("Riverside apartment").shouldBe(visible);
        String url = browser.getWebDriver().getCurrentUrl();
        assertThat(url).contains("area=", "checkIn=", "checkOut=");
        link.click();
        new ListingPage(browser).heading().shouldHave(exactText("Riverside apartment"));
        browser.back();
        discovery.resultLink("Riverside apartment").shouldBe(visible);
        discovery.results().shouldHave(text("for 1 night"));
        assertThat(browser.getWebDriver().getCurrentUrl()).isEqualTo(url);
        browser.refresh();
        discovery.results().shouldHave(text("for 1 night"));
        assertThat(browser.getWebDriver().getCurrentUrl()).isEqualTo(url);
    }

    @Test(groups = "smoke")
    public void groupSearchSurvivesSignInAndReturnFromListing() throws Exception {
        startBrowser(true);
        var deployment = new SmokeDeployment();
        fixtures = new BrowserFixtures(deployment);
        String title = "Group stay " + UUID.randomUUID();
        fixtures.publishedMapPin(title, 4, 300);
        LocalDate today = LocalDate.now(ZoneId.of("Europe/Warsaw"));
        browser.open("/");
        new ReservationSteps(browser).searchForGroupStay(today, today.plusDays(3), today.plusDays(5), 4, "600");

        discovery.results().shouldHave(text("600.00 for 2 nights"));
        var result = discovery.resultLink(title).shouldBe(visible);
        discovery.pin(title).shouldHave(attribute("href", result.getAttribute("href")));
        result.click();
        var page = new ListingPage(browser);
        page.reservation().requestQuote();
        page.reservation().signInToHoldDates();
        new LoginPage(browser).submitCredentials(deployment.renter.username(), deployment.renter.password());
        page.backToResults().click();

        discovery.filters().guests().shouldHave(value("4"));
        discovery.filters().budget().shouldHave(value("600"));
        discovery.resultLink(title).shouldBe(visible);
        discovery.filters().budget().setValue("599.99");
        discovery.filters().search();
        discovery.resultLink(title).shouldNot(exist);
        discovery.results().shouldHave(text("Rentals in this area ("));
        discovery.pin(title).shouldNot(exist);
    }

    @Test(groups = "smoke")
    public void changingCapacityIgnoresLateResultsFromTheUnfilteredSearch() {
        startBrowser(true);
        try (var searches = new ListingSearchStub(browser)) {
            searches.delaySecondPage(true);
            browser.open("/");
            discovery.pin("First page listing").shouldBe(visible);
            searches.keepNextPageInFlight();
            requestSecondPage(searches);
            var filters = discovery.filters();
            filters.guests().setValue("4");
            filters.search();
            discovery.pin("Group rental").shouldBe(visible);
            searches.deliver("Obsolete card page");

            discovery.resultLink("Group rental").shouldBe(visible);
            discovery.pin("Obsolete card page").shouldNot(exist);
            discovery.resultLink("Obsolete card page").shouldNot(exist);
            discovery.overviewButton().shouldNot(exist);
        }
    }

    @Test(groups = "smoke")
    public void loadingMoreAppendsCardsForTheCurrentSearch() {
        startBrowser(false);
        try (var searches = new ListingSearchStub(browser)) {
            searches.delaySecondPage(false);
            browser.open("/");
            requestSecondPage(searches);
            searches.release("Second page listing");

            discovery.resultLink("Second page listing").shouldBe(visible);
            discovery.resultLink("First page listing").shouldBe(visible);
        }
    }

    @Test(groups = "smoke")
    public void obsoleteCardPageCannotOverwriteDatedResults() {
        startBrowser(false, "1440x1000");
        try (var searches = new ListingSearchStub(browser)) {
            searches.delaySecondPage(false);
            browser.open("/");
            discovery.results().shouldHave(text("The map is unavailable."));
            changeDatesWhileLoadingMore(searches);
            searches.release("Obsolete card page");

            discovery.resultLink("Dated viewport listing").shouldBe(visible);
            discovery.resultLink("Obsolete card page").shouldNot(exist);
        }
    }

    @Test(groups = "smoke")
    public void datedPinsAndCardsStayInSyncAfterObsoletePagination() {
        startBrowser(true);
        try (var searches = new ListingSearchStub(browser)) {
            searches.delaySecondPage(true);
            browser.open("/");
            discovery.pin("First page listing").shouldBe(visible);
            searches.keepNextPageInFlight();
            changeDatesWhileLoadingMore(searches);
            discovery.pin("Dated viewport listing").shouldBe(visible);
            searches.deliver("Obsolete card page");

            discovery.pin("Dated viewport listing").shouldBe(visible);
            discovery.resultLink("Dated viewport listing").shouldBe(visible);
            discovery.pin("Obsolete card page").shouldNot(exist);
            discovery.resultLink("Obsolete card page").shouldNot(exist);
        }
    }

    @Test(groups = "smoke")
    public void searchDistinguishesErrorsFromEmptyAndRecovers() {
        startBrowser(false);
        try (var searches = new ListingSearchStub(browser)) {
            searches.unavailable();
            browser.open("/");
            discovery.results().shouldHave(text("Rentals could not be loaded."));
            searches.empty();
            browser.refresh();
            discovery.results().shouldHave(text("No rentals in this area."))
                    .shouldNotHave(text("Rentals could not be loaded."));
            searches.available("Available again");
            browser.refresh();
            discovery.resultLink("Available again").shouldBe(visible);
        }
    }

    @Test(groups = "smoke")
    public void narrowViewportSupportsKeyboardBookingWithoutTheMap() throws Exception {
        startBrowser(false);
        var deployment = new SmokeDeployment();
        fixtures = new BrowserFixtures(deployment);
        String title = "Keyboard booking " + UUID.randomUUID();
        String listing = fixtures.publishedListing(title, "Fictional 11, Warsaw");
        new AuthenticationSteps(browser).signIn(deployment.renter.username(), deployment.renter.password());
        var listingPage = new ListingPage(browser);
        var reservation = listingPage.reservation();
        var trips = new TripsPage(browser);
        browser.open("/");
        discovery.resultLink(title).shouldBe(visible);
        discovery.canvas().shouldNot(exist);
        discovery.showMap();
        discovery.results().shouldHave(text("The map is unavailable."));
        openListingByKeyboard(title);
        listingPage.heading().shouldHave(exactText(title));

        LocalDate today = LocalDate.now();
        new ReservationSteps(browser).selectStayDates(today, today.plusDays(1), today.plusDays(2));
        reservation.estimateButton().sendKeys(Keys.ENTER);
        reservation.root().shouldHave(text("Estimated total"));
        reservation.quoteButton().shouldBe(visible).sendKeys(Keys.ENTER);
        reservation.holdButton().shouldBe(visible).sendKeys(Keys.ENTER);
        listingPage.body().shouldHave(text("Your dates are held"));
        reservation.checkoutLink().shouldBe(visible).sendKeys(Keys.ENTER);
        trips.heading().shouldHave(exactText("Trips"));
        assertThat(browser.getWebDriver().getCurrentUrl()).contains("/trips?hold=");
        trips.reservation("/listings/" + listing).payButton().shouldBe(visible).sendKeys(Keys.ENTER);
        trips.booking(title).root().shouldHave(text("Confirmed"));
    }

    private void openListingByKeyboard(String title) {
        var link = discovery.resultLink(title).shouldBe(visible).toWebElement();
        var keyboard = new Actions(browser.getWebDriver());
        for (int tabs = 0; tabs < 30 && !browser.switchTo().activeElement().equals(link); tabs++) {
            keyboard.sendKeys(Keys.TAB).perform();
        }
        assertThat(browser.switchTo().activeElement()).isEqualTo(link);
        assertThat(browser.<Boolean>executeJavaScript("return arguments[0].matches(':focus-visible')", link)).isTrue();
        keyboard.sendKeys(Keys.ENTER).perform();
    }

    @Test(groups = "smoke")
    public void mobileListLoadsTheMapOnDemandAndRetainsDates() {
        startBrowser(true, "390x844");
        browser.open("/");
        discovery.heading().shouldBe(visible);
        assertThat(new NavigationHeader(browser).isAbove(discovery.heading())).isTrue();
        searchOneNightStay();
        discovery.results().shouldHave(text("for 1 night"));
        discovery.canvas().shouldNot(exist);
        discovery.showMap();
        discovery.canvas().shouldBe(visible);
        discovery.showList();
        discovery.canvas().shouldNot(exist);
        discovery.results().shouldHave(text("for 1 night"));
        discovery.resultLink("Riverside apartment").shouldBe(visible);
    }

    private void requestSecondPage(ListingSearchStub searches) {
        discovery.resultLink("First page listing").shouldBe(visible);
        discovery.loadMore();
        searches.awaitRequest("Undated listing search with cursor=page-two");
    }

    private void changeDatesWhileLoadingMore(ListingSearchStub searches) {
        requestSecondPage(searches);
        searchOneNightStay();
        discovery.resultLink("Dated viewport listing").shouldBe(visible);
    }

    private void searchOneNightStay() {
        LocalDate today = LocalDate.now(ZoneId.of("Europe/Warsaw"));
        new ReservationSteps(browser).searchForStay(today, today.plusDays(2), today.plusDays(3));
    }

    private void startBrowser(boolean mapAvailable) {
        startBrowser(mapAvailable, mapAvailable ? "1440x1000" : "390x844");
    }

    private void startBrowser(boolean mapAvailable, String size) {
        var chrome = new ChromeOptions().enableBiDi();
        chrome.addArguments(mapAvailable ? "--enable-unsafe-swiftshader" : "--disable-webgl");
        browser = new SelenideDriver(BrowserConfiguration.chrome(BASE_URL, size, 15_000).browserCapabilities(chrome));
        discovery = new DiscoveryPage(browser);
    }
}
