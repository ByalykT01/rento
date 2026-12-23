package pl.rento.smoke;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;

import javax.imageio.ImageIO;

import com.codeborne.selenide.SelenideConfig;
import com.codeborne.selenide.SelenideDriver;
import org.openqa.selenium.WindowType;
import org.openqa.selenium.bidi.module.Network;
import org.openqa.selenium.bidi.network.AddInterceptParameters;
import org.openqa.selenium.bidi.network.ContinueRequestParameters;
import org.openqa.selenium.bidi.network.ProvideResponseParameters;
import org.openqa.selenium.bidi.network.InterceptPhase;
import org.openqa.selenium.bidi.network.UrlPattern;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.chromium.HasCdp;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

import static com.codeborne.selenide.Condition.exactText;
import static com.codeborne.selenide.Condition.exist;
import static com.codeborne.selenide.Condition.image;
import static com.codeborne.selenide.Condition.text;
import static com.codeborne.selenide.Condition.visible;
import static com.codeborne.selenide.CollectionCondition.exactTexts;
import static io.restassured.http.ContentType.JSON;
import static org.assertj.core.api.Assertions.assertThat;
import static pl.rento.smoke.SmokeDeployment.BASE_URL;
import static pl.rento.smoke.SmokeDeployment.requestAs;

public class BrowserSmokeIT {
    private static final String WARSAW_MAP = "/maps/warsaw.geojson";

    private final SelenideDriver browser = new SelenideDriver(new SelenideConfig()
            .baseUrl(BASE_URL)
            .browser("chrome")
            .headless(true)
            .browserSize("1440x1000")
            .timeout(10_000)
            .reportsFolder("target/selenide")
            .browserCapabilities(new ChromeOptions()
                    .addArguments("--enable-unsafe-swiftshader")
                    .enableBiDi()));
    private final RenterPages renter = new RenterPages(browser);
    private SmokeDeployment deployment;

    @BeforeClass(alwaysRun = true)
    public void loadDemoSettings() throws IOException {
        deployment = new SmokeDeployment();
    }

    @AfterMethod(alwaysRun = true)
    public void closeBrowser() {
        browser.close();
    }

    @Test(groups = "smoke")
    public void tripsSurviveReloadAndHistoryButNotLogout() {
        renter.signIn(deployment.renter);
        browser.$("header a[href='/trips']").click();
        browser.$("h1").shouldHave(exactText("Trips"));
        browser.refresh();
        browser.$("h1").shouldHave(exactText("Trips"));
        browser.$("header a[href='/messages']").click();
        browser.$("h1").shouldHave(exactText("Messages"));
        browser.back();
        browser.$("h1").shouldHave(exactText("Trips"));
        var driver = browser.getWebDriver();
        String tripsTab = driver.getWindowHandle();
        driver.switchTo().newWindow(WindowType.TAB);
        browser.open("/logout");
        browser.$("button[type=submit]").click();
        browser.$$("a").findBy(exactText("Sign in as a renter")).shouldBe(visible);
        driver.switchTo().window(tripsTab);
        browser.$("main a[href='/login']").shouldBe(visible);
        browser.$("body").shouldNotHave(text(deployment.renter.username()));
        browser.$("section[aria-live]").shouldNot(exist);
    }

    @Test(groups = "smoke")
    public void ownerUploadsPublishesAndRemovesAPhotoInBrowser() throws Exception {
        var owner = deployment.signIn(deployment.owner);
        String title = "Photo smoke " + UUID.randomUUID();
        String listing = deployment.createPrivateDraft(owner, title, "Fictional 11, Warsaw")
                .then().statusCode(201).extract().path("id");
        var file = Files.createTempFile("rento-photo-test-", ".png");
        try {
            ImageIO.write(new BufferedImage(48, 32, BufferedImage.TYPE_INT_RGB), "png", file.toFile());
            renter.signIn(deployment.owner);

            var row = browser.$$("ul.owner-list > li").findBy(text(title));
            row.$$("button").findBy(exactText("Manage photos")).click();
            row.$("input[type=file]").uploadFile(file.toFile());
            row.$$("button").findBy(exactText("Upload photo")).click();
            row.$("img[alt='Photo 1']").shouldHave(image);
            row.$("input[type=file]").uploadFile(file.toFile());
            row.$$("button").findBy(exactText("Upload photo")).click();
            row.$("img[alt='Photo 2']").shouldHave(image);
            row.$$("button").findBy(exactText("Publish")).click();
            row.$$("a").findBy(exactText("View listing")).click();

            var published = browser.$("[aria-label='Listing photos'] img").shouldHave(image);
            String photoUrl = published.getAttribute("src");
            var gallery = browser.$("[aria-label='Listing photos']");
            gallery.$$("button").findBy(exactText("Next photo")).click();
            gallery.$("img[alt='" + title + ", photo 2']").shouldHave(image);
            gallery.shouldHave(text("2 of 2"));
            gallery.$$("button").findBy(exactText("Previous photo")).click();
            gallery.$("img[alt='" + title + ", photo 1']").shouldHave(image);
            var request = SmokeDeployment.request();
            request.get(photoUrl).then().statusCode(200).contentType("image/jpeg");

            browser.open("/owner");
            row.$$("button").findBy(exactText("Unpublish")).click();
            row.$$("button").findBy(exactText("Manage photos")).click();
            row.$("button[aria-label='Remove photo 2']").click();
            row.$("img[alt='Photo 2']").shouldNot(exist);
            row.$("button[aria-label='Remove photo 1']").click();
            row.shouldHave(text("No photos yet."));
            row.$$("button").findBy(exactText("Publish")).click();
            row.$$("a").findBy(exactText("View listing")).click();
            browser.$("h1").shouldHave(exactText(title));
            browser.$("[aria-label='Listing photos']").shouldNot(exist);
            request.get(photoUrl).then().statusCode(404);
            deployment.setPublication(owner, listing, false).then().statusCode(200);
            browser.refresh();
            browser.$("h1").shouldHave(exactText("Rental unavailable"));
            browser.$("main a[href='/']").shouldBe(visible);
        } finally {
            Files.deleteIfExists(file);
            deployment.setPublication(owner, listing, false).then().statusCode(200);
        }
    }

    @Test(groups = "smoke")
    public void mapLoadsBundledWarsawDataAndOpensListing() throws Exception {
        String title = "Isolated map pin " + UUID.randomUUID();
        var owner = deployment.signIn(deployment.owner);
        String listing = requestAs(owner).contentType(JSON).body(Map.of(
                "title", title, "longitude", 21.071, "latitude", 52.211, "nightlyRatePln", 250))
                .post("/api/owner/listings").then().statusCode(201).extract().path("id");
        deployment.setPublication(owner, listing, true).then().statusCode(200);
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
            renter.listingHeading().shouldHave(exactText(title));
        } finally {
            deployment.setPublication(owner, listing, false).then().statusCode(200);
        }
    }

    @Test(groups = "smoke")
    public void longConversationLoadsRecentMessagesAndCanReadOlderOnes() {
        var owner = deployment.signIn(deployment.owner);
        var sender = deployment.signIn(deployment.renter);
        String title = "Message history smoke listing " + UUID.randomUUID();
        String listingId = deployment.createPrivateDraft(owner, title, "Fictional 11, Warsaw")
                .then().statusCode(201).extract().path("id");
        deployment.setPublication(owner, listingId, true).then().statusCode(200);
        String conversation = requestAs(sender).put("/api/renter/conversations/{id}", listingId)
                .then().statusCode(200).extract().path("id");
        for (int i = 1; i <= 51; i++) {
            requestAs(sender).contentType(JSON).body(Map.of("body", "History entry #" + i))
                    .put("/api/conversations/{id}/messages/{clientMessageId}", conversation, UUID.randomUUID())
                    .then().statusCode(200);
        }

        renter.signIn(deployment.renter);
        browser.open("/messages?conversation=" + conversation);
        var history = browser.$("[aria-label='Message history']");
        history.shouldHave(text("History entry #51"));
        history.$("li p").shouldHave(exactText("History entry #2"));
        browser.$$("button").findBy(exactText("Load older messages")).click();
        history.$("li p").shouldHave(exactText("History entry #1"));
    }

    @Test(groups = "smoke")
    public void openConversationCatchesUpAcrossPagesAfterReconnect() {
        var owner = deployment.signIn(deployment.owner);
        var sender = deployment.signIn(deployment.renter);
        String listing = deployment.createPrivateDraft(owner, "Reconnect smoke " + UUID.randomUUID(), "Fictional 11, Warsaw")
                .then().statusCode(201).extract().path("id");
        deployment.setPublication(owner, listing, true).then().statusCode(200);
        String conversation = requestAs(sender).put("/api/renter/conversations/{id}", listing)
                .then().statusCode(200).extract().path("id");
        var messages = IntStream.rangeClosed(0, 101).mapToObj(index -> "Reconnect entry #" + index).toList();
        sendMessage(sender, conversation, messages.getFirst());

        renter.signIn(deployment.owner);
        browser.open("/messages?conversation=" + conversation);
        var history = browser.$("[aria-label='Message history']").$$("li p");
        history.shouldHave(exactTexts(messages.getFirst()));

        var interrupted = new AtomicBoolean();
        try (var network = new Network(browser.getWebDriver())) {
            network.onBeforeRequestSent(event -> {
                if (!event.isBlocked()) return;
                String request = event.getRequest().getRequestId();
                if (event.getRequest().getUrl().endsWith("?after=51") && interrupted.compareAndSet(false, true)) {
                    network.failRequest(request);
                } else {
                    network.continueRequest(new ContinueRequestParameters(request));
                }
            });
            String intercept = network.addIntercept(new AddInterceptParameters(InterceptPhase.BEFORE_REQUEST_SENT)
                    .urlPattern(new UrlPattern().pathname("/api/conversations/" + conversation + "/messages")));
            setBrowserOffline(true);
            try {
                assertThat(browser.<Boolean>executeJavaScript("return navigator.onLine")).isFalse();
                UUID retryId = UUID.randomUUID();
                sendMessage(sender, conversation, messages.get(1), retryId);
                sendMessage(sender, conversation, messages.get(1), retryId);
                messages.subList(2, messages.size()).forEach(message -> sendMessage(sender, conversation, message));
            } finally {
                setBrowserOffline(false);
            }
            history.shouldHave(exactTexts(messages.toArray(String[]::new)));
            assertThat(interrupted).isTrue();
            network.removeIntercept(intercept);
        }
        var inbox = browser.$("[aria-label='Conversations'] [aria-current='page']");
        var markRead = browser.$$("button").findBy(exactText("Mark as read"));
        inbox.shouldHave(text("Unread"));
        try (var network = new Network(browser.getWebDriver())) {
            network.onBeforeRequestSent(event -> {
                if (event.isBlocked()) network.failRequest(event.getRequest().getRequestId());
            });
            String intercept = network.addIntercept(new AddInterceptParameters(InterceptPhase.BEFORE_REQUEST_SENT)
                    .urlPattern(new UrlPattern().pathname("/api/conversations/" + conversation + "/read")));
            markRead.click();
            browser.$("main").shouldHave(text("Could not mark messages as read."));
            inbox.shouldHave(text("Unread"));
            network.removeIntercept(intercept);
        }

        var driver = browser.getWebDriver();
        String original = driver.getWindowHandle();
        driver.switchTo().newWindow(WindowType.TAB);
        String otherTab = driver.getWindowHandle();
        browser.open("/messages?conversation=" + conversation);
        inbox.shouldHave(text("Unread"));
        driver.switchTo().window(original);
        markRead.click();
        inbox.shouldNotHave(text("Unread"));
        driver.switchTo().window(otherTab);
        inbox.shouldNotHave(text("Unread"));
        browser.refresh();
        history.shouldHave(exactTexts(messages.subList(52, 102).toArray(String[]::new)));

        browser.open("/logout");
        browser.$("button[type=submit]").click();
        browser.$$("a").findBy(exactText("Sign in as a renter")).shouldBe(visible);
        renter.signIn(deployment.renter);
        browser.open("/messages?conversation=" + conversation);
        inbox.shouldBe(visible).shouldNotHave(text("Unread"));
        browser.$("[aria-label='Message history'] li strong").shouldHave(exactText("You"));
    }

    private void setBrowserOffline(boolean offline) {
        var chrome = (HasCdp) browser.getWebDriver();
        chrome.executeCdpCommand("Network.emulateNetworkConditions", Map.of(
                "offline", offline, "latency", 0, "downloadThroughput", -1, "uploadThroughput", -1));
    }

    private void sendMessage(SmokeDeployment.Session sender, String conversation, String body) {
        sendMessage(sender, conversation, body, UUID.randomUUID());
    }

    private void sendMessage(SmokeDeployment.Session sender, String conversation, String body, UUID clientId) {
        requestAs(sender).contentType(JSON).body(Map.of("body", body))
                .put("/api/conversations/{id}/messages/{clientMessageId}", conversation, clientId)
                .then().statusCode(200);
    }

    @Test(groups = "smoke")
    public void changedPriceAndUnavailableDatesRequireAnotherReview() {
        var owner = deployment.signIn(deployment.owner);
        var account = deployment.signIn(deployment.renter);
        String title = "Quote review " + UUID.randomUUID();
        String listing = deployment.createPrivateDraft(owner, title, "Fictional 11, Warsaw")
                .then().statusCode(201).extract().path("id");
        deployment.setPublication(owner, listing, true).then().statusCode(200);
        LocalDate checkIn = LocalDate.now().plusDays(21);
        var dates = Map.of("checkIn", checkIn.toString(), "checkOut", checkIn.plusDays(2).toString());
        String path = "/listings/" + listing + "?checkIn=" + checkIn + "&checkOut=" + checkIn.plusDays(2);

        renter.signIn(deployment.renter);
        browser.open(path);
        var panel = browser.$("[aria-labelledby='estimate-heading']");
        renter.quoteButton().click();
        panel.shouldHave(text("Quoted total"), text("500.00"));

        deployment.setPublication(owner, listing, false).then().statusCode(200);
        requestAs(owner).contentType(JSON).body(Map.of("title", title, "nightlyRatePln", 300,
                        "privateLocation", Map.of("address", "Fictional 11, Warsaw", "longitude", 21.013, "latitude", 52.249)))
                .put("/api/owner/listings/{id}", listing).then().statusCode(200);
        deployment.setPublication(owner, listing, true).then().statusCode(200);

        renter.holdButton().click();
        panel.shouldHave(text("The rate changed"));
        renter.holdButton().shouldNot(exist);
        assertNoHold(account, listing);
        renter.quoteButton().click();
        panel.shouldHave(text("Quoted total"), text("600.00"));

        String block = requestAs(owner).contentType(JSON).body(dates)
                .post("/api/owner/listings/{id}/blocks", listing).then().statusCode(201).extract().path("id");
        panel.$$("button").findBy(exactText("Estimate stay")).click();
        panel.shouldHave(text("These dates are no longer available"));
        panel.shouldNotHave(text("Quoted total"));
        renter.holdButton().shouldNot(exist);
        assertNoHold(account, listing);

        requestAs(owner).delete("/api/owner/listings/{id}/blocks/{blockId}", listing, block).then().statusCode(204);
        panel.$$("button").findBy(exactText("Check availability again")).click();
        renter.quoteButton().click();
        panel.shouldHave(text("Quoted total"));
        block = requestAs(owner).contentType(JSON).body(dates)
                .post("/api/owner/listings/{id}/blocks", listing).then().statusCode(201).extract().path("id");
        renter.holdButton().click();
        panel.shouldHave(text("These dates are no longer available"));
        renter.holdButton().shouldNot(exist);
        assertNoHold(account, listing);

        requestAs(owner).delete("/api/owner/listings/{id}/blocks/{blockId}", listing, block).then().statusCode(204);
        panel.$$("button").findBy(exactText("Check availability again")).click();
        renter.quoteButton().click();
        panel.shouldHave(text("Quoted total"), text("600.00"));
        renter.holdButton().click();
        panel.shouldHave(text("Your dates are held"), text("600.00"));
    }

    @Test(groups = "smoke")
    public void signInReturnsToStayAndExpiredQuoteCanBeReplaced() {
        var owner = deployment.signIn(deployment.owner);
        String title = "Sign-in stay " + UUID.randomUUID();
        String listing = deployment.createPrivateDraft(owner, title, "Fictional 12, Warsaw")
                .then().statusCode(201).extract().path("id");
        deployment.setPublication(owner, listing, true).then().statusCode(200);
        LocalDate checkIn = LocalDate.now().plusDays(28);
        String path = "/listings/" + listing + "?checkIn=" + checkIn + "&checkOut=" + checkIn.plusDays(2);
        browser.open(path);
        var panel = browser.$("[aria-labelledby='estimate-heading']");
        renter.quoteButton().click();
        panel.$$("a").findBy(exactText("Sign in to hold dates")).click();
        browser.$("#username").setValue(deployment.renter.username());
        browser.$("#password").setValue(deployment.renter.password());
        browser.$("button[type=submit]").click();
        renter.listingHeading().shouldHave(exactText(title));
        assertThat(browser.getWebDriver().getCurrentUrl()).contains("checkIn=" + checkIn, "checkOut=" + checkIn.plusDays(2));
        renter.holdButton().shouldNot(exist);
        renter.quoteButton().click();

        var expired = new AtomicBoolean();
        try (var network = new Network(browser.getWebDriver())) {
            network.onBeforeRequestSent(event -> {
                if (!event.isBlocked()) return;
                String request = event.getRequest().getRequestId();
                if (event.getRequest().getUrl().startsWith(BASE_URL + "/api/renter/holds/")
                        && expired.compareAndSet(false, true)) {
                    network.provideResponse(new ProvideResponseParameters(request).statusCode(410));
                } else {
                    network.continueRequest(new ContinueRequestParameters(request));
                }
            });
            String intercept = network.addIntercept(new AddInterceptParameters(InterceptPhase.BEFORE_REQUEST_SENT));
            renter.holdButton().click();
            panel.shouldHave(text("This quote is no longer available"));
            renter.holdButton().shouldNot(exist);
            network.removeIntercept(intercept);
        }
        assertThat(expired).isTrue();
        renter.quoteButton().click();
        renter.holdButton().click();
        panel.shouldHave(text("Your dates are held"));
    }

    private void assertNoHold(SmokeDeployment.Session account, String listing) {
        var active = requestAs(account).get("/api/renter/holds").then().statusCode(200).extract().response();
        assertThat(active.jsonPath().getList("unitId", String.class)).doesNotContain(listing);
    }

    @Test(groups = "smoke")
    public void renterCanRevealConfirmedAddressUntilCancellation() {
        String title = "Browser smoke studio " + UUID.randomUUID();
        String address = "Fictional 7, Warsaw";
        var owner = deployment.signIn(deployment.owner);
        String listingId = deployment.createPrivateDraft(owner, title, address)
                .then().statusCode(201).extract().path("id");
        deployment.setPublication(owner, listingId, true).then().statusCode(200);
        String listingPath = "/listings/" + listingId;
        LocalDate checkIn = LocalDate.now().plusDays(14);

        renter.signIn(deployment.renter);
        browser.open(listingPath + "?checkIn=" + checkIn + "&checkOut=" + checkIn.plusDays(2));
        renter.listingHeading().shouldHave(exactText(title));
        browser.$("body").shouldNotHave(text(address));
        renter.quoteButton().click();
        renter.holdButton().click();
        var panel = browser.$("[aria-labelledby='estimate-heading']").shouldHave(text("Your dates are held"));
        String heldUntil = panel.$("time").getAttribute("datetime");
        browser.refresh();
        panel.shouldHave(text("Your dates are held"));
        assertThat(panel.$("time").getAttribute("datetime")).isEqualTo(heldUntil);
        String heldUntilLabel = panel.$("time").getText();
        browser.open("/listings/" + listingId.toUpperCase(java.util.Locale.ROOT)
                + "?checkIn=" + checkIn + "&checkOut=" + checkIn.plusDays(2));
        panel.shouldHave(text("Your dates are held"));
        renter.quoteButton().shouldNot(exist);

        String otherListing = deployment.createPrivateDraft(owner, "Other held rental " + UUID.randomUUID(), "Fictional 8, Warsaw")
                .then().statusCode(201).extract().path("id");
        deployment.setPublication(owner, otherListing, true).then().statusCode(200);
        String otherQuote = requestAs(deployment.signIn(deployment.renter)).contentType(JSON)
                .body(Map.of("checkIn", checkIn.toString(), "checkOut", checkIn.plusDays(2).toString()))
                .post("/api/listings/{id}/stay-quotes", otherListing).then().statusCode(201).extract().path("id");
        requestAs(deployment.signIn(deployment.renter)).put("/api/renter/holds/{quoteId}", otherQuote).then().statusCode(200);

        browser.$$("a").findBy(exactText("Continue to checkout")).click();
        browser.$("h2").shouldHave(exactText("Selected reservation"));
        assertThat(browser.getWebDriver().getCurrentUrl()).contains("/trips?hold=");
        var selected = browser.$("li:has(a[href^='" + listingPath + "?'])");
        selected.shouldHave(text(title), text("Warsaw time"));
        selected.$("time").shouldHave(exactText(heldUntilLabel));
        browser.refresh();
        selected.shouldHave(text(title));
        browser.$("li:has(a[href^='/listings/" + otherListing + "?'])").shouldNot(exist);
        renter.payButton(listingPath).click();
        var booking = renter.booking(title);
        booking.button("Show address").click();
        booking.row().shouldHave(text(address));

        booking.button("Hide address").click();
        browser.$("body").shouldNotHave(text(address));
        booking.button("Show address").click();
        booking.row().shouldHave(text(address));

        booking.button("Cancel booking").click();
        var dialog = browser.$("[role='dialog']");
        dialog.shouldHave(text("Cancel booking?"), text("500.00"), text("No real money was charged"));
        dialog.$$("button").findBy(exactText("Keep booking")).click();
        booking.row().shouldHave(text("Confirmed"));
        booking.button("Cancel booking").click();
        dialog.$$("button").findBy(exactText("Confirm cancellation")).click();
        booking.row().shouldHave(text("Cancelled"));
        browser.$("body").shouldNotHave(text(address));
        booking.button("Show address").shouldNot(exist);
        booking.button("Hide address").shouldNot(exist);
    }
}
