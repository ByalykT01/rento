package pl.rento.smoke;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import com.codeborne.selenide.SelenideDriver;
import org.openqa.selenium.Keys;
import org.openqa.selenium.bidi.BiDiException;
import org.openqa.selenium.bidi.module.Network;
import org.openqa.selenium.bidi.network.AddInterceptParameters;
import org.openqa.selenium.bidi.network.BytesValue;
import org.openqa.selenium.bidi.network.Header;
import org.openqa.selenium.bidi.network.InterceptPhase;
import org.openqa.selenium.bidi.network.ProvideResponseParameters;
import org.openqa.selenium.bidi.network.UrlPattern;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.interactions.Actions;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.Test;
import pl.rento.smoke.framework.BrowserConfiguration;
import pl.rento.smoke.pages.DiscoveryPage;
import pl.rento.smoke.pages.ListingPage;
import pl.rento.smoke.steps.AuthenticationSteps;
import pl.rento.smoke.steps.ReservationSteps;
import pl.rento.smoke.pages.NavigationHeader;
import pl.rento.smoke.pages.TripsPage;

import static com.codeborne.selenide.Condition.exactText;
import static com.codeborne.selenide.Condition.exist;
import static com.codeborne.selenide.Condition.text;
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
    public void obsoleteMapSearchCannotReplaceTheLatestPinsOrCards() throws Exception {
        startBrowser(true);
        browser.open("/");
        var zoom = discovery.zoomInButton().shouldBe(visible);
        discovery.resultLink("Riverside apartment").shouldBe(visible);

        try (var network = new Network(browser.getWebDriver())) {
            var firstRequest = new LinkedBlockingQueue<String>();
            var heldFirstRequest = new AtomicBoolean();
            network.onBeforeRequestSent(event -> {
                if (!event.isBlocked()) return;
                String request = event.getRequest().getRequestId();
                if (heldFirstRequest.compareAndSet(false, true)) {
                    firstRequest.add(request);
                } else {
                    // The animated zoom can issue another search before the map settles.
                    respondToViewport(network, request, "Latest viewport listing");
                }
            });
            interceptSearch(network);

            zoom.click();
            String earlier = firstRequest.poll(5, TimeUnit.SECONDS);
            assertThat(earlier).isNotNull();
            zoom.click();
            discovery.pin("Latest viewport listing").shouldBe(visible);
            discovery.resultLink("Latest viewport listing").shouldBe(visible);

            respondToViewport(network, earlier, "Obsolete viewport listing");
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
    public void obsoleteCardPageCannotOverwriteDatedResults() throws Exception {
        startBrowser(false, "1440x1000");
        var heldPage = new LinkedBlockingQueue<String>();
        try (var network = new Network(browser.getAndCheckWebDriver())) {
            network.onBeforeRequestSent(event -> {
                if (!event.isBlocked()) return;
                String request = event.getRequest().getRequestId();
                String url = event.getRequest().getUrl();
                if (url.contains("checkIn=")) {
                    respondToViewport(network, request, "Dated viewport listing");
                } else if (url.contains("cursor=")) {
                    heldPage.add(request);
                } else {
                    respond(network, request, 200, result("First page listing")
                            .replace("\"truncated\":false,\"total\":1,\"nextCursor\":null",
                                    "\"truncated\":true,\"total\":101,\"nextCursor\":\"page-two\""));
                }
            });
            interceptSearch(network);
            browser.open("/");
            discovery.results().shouldHave(text("The map is unavailable."));
            discovery.resultLink("First page listing").shouldBe(visible);
            discovery.loadMore();
            String obsolete = heldPage.poll(5, TimeUnit.SECONDS);
            assertThat(obsolete).isNotNull();
            searchOneNightStay();
            discovery.resultLink("Dated viewport listing").shouldBe(visible);
            respondToViewport(network, obsolete, "Obsolete card page");
            discovery.resultLink("Obsolete card page").shouldNot(exist);
            discovery.resultLink("Dated viewport listing").shouldBe(visible);
        }
    }

    @Test(groups = "smoke")
    public void searchDistinguishesErrorsFromEmptyAndRecovers() {
        startBrowser(false);
        try (var network = new Network(browser.getAndCheckWebDriver())) {
            var phase = new AtomicInteger(0);
            network.onBeforeRequestSent(event -> {
                if (!event.isBlocked()) return;
                var request = event.getRequest().getRequestId();
                switch (phase.get()) {
                    case 0 -> respond(network, request, 503, "{}");
                    case 1 -> respond(network, request, 200, """
                            {"listings":[],"truncated":false,"total":0,"features":[],"nextCursor":null}
                            """);
                    default -> respond(network, request, 200, result("Available again"));
                }
            });
            interceptSearch(network);

            browser.open("/");
            discovery.results().shouldHave(text("Rentals could not be loaded."));
            phase.set(1);
            browser.refresh();
            discovery.results().shouldHave(text("No rentals in this area."))
                    .shouldNotHave(text("Rentals could not be loaded."));
            phase.set(2);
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
        var link = discovery.resultLink(title).shouldBe(visible).toWebElement();
        var keyboard = new Actions(browser.getWebDriver());
        for (int tabs = 0; tabs < 30 && !browser.switchTo().activeElement().equals(link); tabs++) {
            keyboard.sendKeys(Keys.TAB).perform();
        }
        assertThat(browser.switchTo().activeElement()).isEqualTo(link);
        assertThat(browser.<Boolean>executeJavaScript("return arguments[0].matches(':focus-visible')", link)).isTrue();
        keyboard.sendKeys(Keys.ENTER).perform();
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

    private void interceptSearch(Network network) {
        network.addIntercept(new AddInterceptParameters(InterceptPhase.BEFORE_REQUEST_SENT)
                .urlPattern(new UrlPattern().pathname("/api/listings")));
    }

    private void respond(Network network, String request, int status, String body) {
        network.provideResponse(new ProvideResponseParameters(request).statusCode(status)
                .headers(List.of(new Header("Content-Type", new BytesValue(BytesValue.Type.STRING, "application/json"))))
                .body(new BytesValue(BytesValue.Type.STRING, body)));
    }

    private void respondToViewport(Network network, String request, String title) {
        try {
            respond(network, request, 200, result(title));
        } catch (BiDiException aborted) {
            assertThat(aborted.getMessage()).containsIgnoringCase("no such request");
        }
    }

    private String result(String title) {
        return """
                {"listings":[{"id":"00000000-0000-0000-0000-000000000001","title":"%s",
                              "longitude":21.025,"latitude":52.23,"price":null}],
                 "truncated":false,"total":1,"nextCursor":null,
                 "features":[{"id":"00000000-0000-0000-0000-000000000001","kind":"point","count":1,
                              "title":"%s","longitude":21.025,"latitude":52.23}]}
                """.formatted(title, title);
    }
}
