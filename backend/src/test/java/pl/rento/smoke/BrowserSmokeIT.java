package pl.rento.smoke;

import java.io.IOException;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import com.codeborne.selenide.SelenideConfig;
import com.codeborne.selenide.SelenideDriver;
import org.openqa.selenium.bidi.module.Network;
import org.openqa.selenium.chrome.ChromeOptions;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

import static com.codeborne.selenide.Condition.exactText;
import static com.codeborne.selenide.Condition.exist;
import static com.codeborne.selenide.Condition.text;
import static com.codeborne.selenide.Condition.visible;
import static org.assertj.core.api.Assertions.assertThat;
import static pl.rento.smoke.SmokeDeployment.BASE_URL;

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
    public void mapLoadsBundledWarsawDataAndOpensListing() throws Exception {
        String title = "Riverside apartment";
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
        }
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
        browser.$("body").shouldHave(text("Your dates are held"));

        browser.open("/");
        renter.payButton(listingPath).click();
        var booking = renter.booking(title);
        booking.button("Show address").click();
        booking.row().shouldHave(text(address));

        booking.button("Cancel booking").click();
        browser.switchTo().alert().accept();
        booking.row().shouldHave(text("Cancelled"));
        browser.$("body").shouldNotHave(text(address));
        booking.button("Show address").shouldNot(exist);
        booking.button("Hide address").shouldNot(exist);
    }
}
