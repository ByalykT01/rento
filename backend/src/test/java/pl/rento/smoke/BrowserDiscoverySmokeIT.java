package pl.rento.smoke;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import com.codeborne.selenide.SelenideConfig;
import com.codeborne.selenide.SelenideDriver;
import com.codeborne.selenide.SelenideElement;
import org.openqa.selenium.By;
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

import static com.codeborne.selenide.Condition.attribute;
import static com.codeborne.selenide.Condition.exactText;
import static com.codeborne.selenide.Condition.exist;
import static com.codeborne.selenide.Condition.text;
import static com.codeborne.selenide.Condition.visible;
import static org.assertj.core.api.Assertions.assertThat;
import static pl.rento.smoke.SmokeDeployment.BASE_URL;

public class BrowserDiscoverySmokeIT {
    private static final String RESULTS = "[aria-label='Find a rental'] [aria-live='polite']";
    private SelenideDriver browser;

    @AfterMethod(alwaysRun = true)
    public void closeBrowser() {
        browser.close();
    }

    @Test(groups = "smoke")
    public void obsoleteMapSearchCannotReplaceTheLatestPinsOrCards() throws Exception {
        startBrowser(true);
        browser.open("/");
        var zoom = browser.$("button[aria-label='Zoom in']").shouldBe(visible);
        var discovery = new DiscoveryPage(browser);
        resultLink("Riverside apartment").shouldBe(visible);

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
            resultLink("Latest viewport listing").shouldBe(visible);

            respondToViewport(network, earlier, "Obsolete viewport listing");
            discovery.pin("Latest viewport listing").shouldBe(visible);
            resultLink("Latest viewport listing").shouldBe(visible);
            discovery.pin("Obsolete viewport listing").shouldNot(exist);
            resultLink("Obsolete viewport listing").shouldNot(exist);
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
            var overview = browser.$$("button").findBy(exactText("City overview"));
            overview.click();
            assertThat(tileStatus.get(10, TimeUnit.SECONDS)).isEqualTo(200);
            browser.$(RESULTS).shouldHave(text("Select a cluster or search dates"));
            new DiscoveryPage(browser).pin("Riverside apartment").shouldNot(exist);
            submitSearchDates();
            overview.shouldNot(exist);
            var results = browser.$(RESULTS).shouldHave(text("Rentals in this area"));
            results.shouldHave(text("for 1 night"));
        }
    }

    @Test(groups = "smoke")
    public void returningFromAListingRestoresTheDatedViewport() {
        startBrowser(true);
        browser.open("/");
        browser.$("button[aria-label='Zoom in']").shouldBe(visible).click();
        submitSearchDates();
        var link = resultLink("Riverside apartment").shouldBe(visible);
        String url = browser.getWebDriver().getCurrentUrl();
        assertThat(url).contains("area=", "checkIn=", "checkOut=");
        link.click();
        browser.$("h1").shouldHave(exactText("Riverside apartment"));
        browser.back();
        resultLink("Riverside apartment").shouldBe(visible);
        browser.$(RESULTS).shouldHave(text("for 1 night"));
        assertThat(browser.getWebDriver().getCurrentUrl()).isEqualTo(url);
        browser.refresh();
        browser.$(RESULTS).shouldHave(text("for 1 night"));
        assertThat(browser.getWebDriver().getCurrentUrl()).isEqualTo(url);
    }

    private void submitSearchDates() {
        LocalDate today = LocalDate.now(ZoneId.of("Europe/Warsaw"));
        chooseDate("Check-in", "checkIn", today, today.plusDays(2));
        chooseDate("Checkout", "checkOut", today, today.plusDays(3));
        browser.$$("button").findBy(exactText("Search dates")).click();
    }

    @Test(groups = "smoke")
    public void obsoleteCardPageCannotOverwriteDatedResults() throws Exception {
        startBrowser(true);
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
            resultLink("First page listing").shouldBe(visible);
            browser.$$("button").findBy(exactText("Load more")).click();
            String obsolete = heldPage.poll(5, TimeUnit.SECONDS);
            assertThat(obsolete).isNotNull();
            submitSearchDates();
            resultLink("Dated viewport listing").shouldBe(visible);
            respondToViewport(network, obsolete, "Obsolete card page");
            resultLink("Obsolete card page").shouldNot(exist);
            new DiscoveryPage(browser).pin("Dated viewport listing").shouldBe(visible);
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
            browser.$(RESULTS).shouldHave(text("Rentals could not be loaded."));
            phase.set(1);
            browser.refresh();
            browser.$(RESULTS).shouldHave(text("No rentals in this area."))
                    .shouldNotHave(text("Rentals could not be loaded."));
            phase.set(2);
            browser.refresh();
            resultLink("Available again").shouldBe(visible);
        }
    }

    @Test(groups = "smoke")
    public void narrowViewportSupportsKeyboardBookingWithoutTheMap() throws Exception {
        startBrowser(false);
        var deployment = new SmokeDeployment();
        var owner = deployment.signIn(deployment.owner);
        String title = "Keyboard booking " + UUID.randomUUID();
        String listing = deployment.createPrivateDraft(owner, title, "Fictional 11, Warsaw")
                .then().statusCode(201).extract().path("id");
        deployment.setPublication(owner, listing, true).then().statusCode(200);
        var renter = new RenterPages(browser);
        renter.signIn(deployment.renter);
        browser.open("/");
        resultLink(title).shouldBe(visible);
        new DiscoveryPage(browser).canvas().shouldNot(exist);
        browser.$$("button").findBy(exactText("Show map")).click();
        browser.$(RESULTS).shouldHave(text("The map is unavailable."));
        var link = resultLink(title).shouldBe(visible).toWebElement();
        var keyboard = new Actions(browser.getWebDriver());
        for (int tabs = 0; tabs < 30 && !browser.switchTo().activeElement().equals(link); tabs++) {
            keyboard.sendKeys(Keys.TAB).perform();
        }
        assertThat(browser.switchTo().activeElement()).isEqualTo(link);
        assertThat(browser.<Boolean>executeJavaScript("return arguments[0].matches(':focus-visible')", link)).isTrue();
        keyboard.sendKeys(Keys.ENTER).perform();
        renter.listingHeading().shouldHave(exactText(title));

        LocalDate today = LocalDate.now();
        chooseDate("Check-in", "checkIn", today, today.plusDays(1));
        chooseDate("Checkout", "checkOut", today, today.plusDays(2));
        browser.$$("button").findBy(exactText("Estimate stay")).sendKeys(Keys.ENTER);
        browser.$("section[aria-labelledby='estimate-heading']").shouldHave(text("Estimated total"));
        renter.quoteButton().shouldBe(visible).sendKeys(Keys.ENTER);
        renter.holdButton().shouldBe(visible).sendKeys(Keys.ENTER);
        browser.$("body").shouldHave(text("Your dates are held"));
        browser.$$("main a").findBy(exactText("Continue to checkout")).shouldBe(visible).sendKeys(Keys.ENTER);
        browser.$("h1").shouldHave(exactText("Trips"));
        assertThat(browser.getWebDriver().getCurrentUrl()).contains("/trips?hold=");
        renter.payButton("/listings/" + listing).shouldBe(visible).sendKeys(Keys.ENTER);
        renter.booking(title).row().shouldHave(text("Confirmed"));
    }

    private void chooseDate(String label, String field, LocalDate today, LocalDate date) {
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

    @Test(groups = "smoke")
    public void mobileListLoadsTheMapOnDemandAndRetainsDates() {
        startBrowser(true, "390x844");
        browser.open("/");
        browser.$("h1").shouldBe(visible);
        assertThat(browser.<Boolean>executeJavaScript("""
                return document.querySelector('header').getBoundingClientRect().bottom
                    <= document.querySelector('h1').getBoundingClientRect().top;
                """)).isTrue();
        submitSearchDates();
        browser.$(RESULTS).shouldHave(text("for 1 night"));
        var map = new DiscoveryPage(browser);
        map.canvas().shouldNot(exist);
        browser.$$("button").findBy(exactText("Show map")).click();
        map.canvas().shouldBe(visible);
        browser.$$("button").findBy(exactText("Show list")).click();
        map.canvas().shouldNot(exist);
        browser.$(RESULTS).shouldHave(text("for 1 night"));
        resultLink("Riverside apartment").shouldBe(visible);
    }

    private void startBrowser(boolean mapAvailable) {
        startBrowser(mapAvailable, mapAvailable ? "1440x1000" : "390x844");
    }

    private void startBrowser(boolean mapAvailable, String size) {
        var chrome = new ChromeOptions().enableBiDi();
        chrome.addArguments(mapAvailable ? "--enable-unsafe-swiftshader" : "--disable-webgl");
        browser = new SelenideDriver(new SelenideConfig()
                .baseUrl(BASE_URL).browser("chrome").headless(true)
                .browserSize(size).timeout(15_000)
                .reportsFolder("target/selenide").browserCapabilities(chrome));
    }

    private SelenideElement resultLink(String title) {
        return browser.$(RESULTS).$$("a").findBy(exactText(title));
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
