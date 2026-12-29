package pl.rento.smoke;

import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import org.openqa.selenium.bidi.module.Network;
import org.openqa.selenium.bidi.network.AddInterceptParameters;
import org.openqa.selenium.bidi.network.ContinueRequestParameters;
import org.openqa.selenium.bidi.network.ProvideResponseParameters;
import org.openqa.selenium.bidi.network.InterceptPhase;
import org.testng.annotations.Test;
import pl.rento.smoke.pages.DiscoveryPage;
import pl.rento.smoke.pages.ListingPage;
import pl.rento.smoke.pages.LoginPage;
import pl.rento.smoke.pages.ReservationPanel;
import pl.rento.smoke.pages.TripsPage;
import pl.rento.smoke.steps.AuthenticationSteps;
import pl.rento.smoke.steps.ReservationSteps;

import static com.codeborne.selenide.Condition.attributeMatching;
import static com.codeborne.selenide.Condition.exactText;
import static com.codeborne.selenide.Condition.exist;
import static com.codeborne.selenide.Condition.text;
import static com.codeborne.selenide.Condition.visible;
import static org.assertj.core.api.Assertions.assertThat;
import static pl.rento.smoke.SmokeDeployment.BASE_URL;

public class ReservationBrowserSmokeIT extends BrowserScenario {
    private final LoginPage login = new LoginPage(browser);
    private final AuthenticationSteps authentication = new AuthenticationSteps(browser);
    private final ReservationSteps reservationSteps = new ReservationSteps(browser);
    private final ListingPage listingPage = new ListingPage(browser);
    private final TripsPage trips = new TripsPage(browser);

    @Test(groups = "smoke")
    public void changedPriceRequiresAnotherQuote() {
        var account = deployment.signIn(deployment.renter);
        String title = "Quote review " + UUID.randomUUID();
        String address = "Fictional 11, Warsaw";
        String listing = fixtures.publishedListing(title, address);
        LocalDate checkIn = LocalDate.now().plusDays(21);

        var reservation = requestQuoteAsRenter(listing, checkIn, checkIn.plusDays(2));
        reservation.root().shouldHave(text("Quoted total"), text("500.00"));

        fixtures.changePublishedNightlyRate(listing, title, address, 300);

        reservation.holdDates();
        reservation.root().shouldHave(text("The rate changed"));
        reservation.holdButton().shouldNot(exist);
        assertThat(fixtures.heldListingIds(account)).doesNotContain(listing);

        reservation.requestQuote();
        reservation.root().shouldHave(text("Quoted total"), text("600.00"));
        reservation.holdDates();
        reservation.root().shouldHave(text("Your dates are held"), text("600.00"));
    }

    @Test(groups = "smoke")
    public void unavailableDatesInvalidateQuotesAndPreventHolds() {
        var account = deployment.signIn(deployment.renter);
        String listing = fixtures.publishedListing("Availability review " + UUID.randomUUID(), "Fictional 11, Warsaw");
        LocalDate checkIn = LocalDate.now().plusDays(21);
        LocalDate checkOut = checkIn.plusDays(2);

        var reservation = requestQuoteAsRenter(listing, checkIn, checkOut);
        reservation.root().shouldHave(text("Quoted total"));

        String block = fixtures.blockDates(listing, checkIn, checkOut);
        reservation.estimateStay();
        reservation.root().shouldHave(text("These dates are no longer available")).shouldNotHave(text("Quoted total"));
        reservation.holdButton().shouldNot(exist);
        assertThat(fixtures.heldListingIds(account)).doesNotContain(listing);

        fixtures.removeBlock(listing, block);
        reservation.checkAvailabilityAgain();
        reservation.requestQuote();
        reservation.root().shouldHave(text("Quoted total"));

        block = fixtures.blockDates(listing, checkIn, checkOut);
        reservation.holdDates();
        reservation.root().shouldHave(text("These dates are no longer available"));
        reservation.holdButton().shouldNot(exist);
        assertThat(fixtures.heldListingIds(account)).doesNotContain(listing);

        fixtures.removeBlock(listing, block);
        reservation.checkAvailabilityAgain();
        reservationSteps.quoteAndHold(reservation);
        reservation.root().shouldHave(text("Your dates are held"), text("500.00"));
    }

    @Test(groups = "smoke")
    public void signInReturnsToStayAndExpiredQuoteCanBeReplaced() {
        String title = "Sign-in stay " + UUID.randomUUID();
        String listing = fixtures.publishedListing(title, "Fictional 12, Warsaw");
        LocalDate checkIn = LocalDate.now().plusDays(28);
        var discovery = new DiscoveryPage(browser);
        browser.open("/?checkIn=" + checkIn + "&checkOut=" + checkIn.plusDays(2));
        var result = discovery.resultLink(title).shouldBe(visible);
        result.shouldHave(attributeMatching("href", ".*area=.*"));
        String searchUrl = browser.getWebDriver().getCurrentUrl();
        result.click();
        var reservation = listingPage.reservation();
        var panel = reservation.root();
        reservation.requestQuote();
        reservation.signInToHoldDates();
        login.submitCredentials(deployment.renter.username(), deployment.renter.password());
        listingPage.heading().shouldHave(exactText(title));
        assertThat(browser.getWebDriver().getCurrentUrl()).contains("checkIn=" + checkIn, "checkOut=" + checkIn.plusDays(2), "area=");
        listingPage.backToResults().click();
        discovery.resultLink(title).shouldBe(visible);
        assertThat(browser.getWebDriver().getCurrentUrl()).isEqualTo(searchUrl);
        discovery.resultLink(title).click();
        listingPage.heading().shouldHave(exactText(title));
        reservation.holdButton().shouldNot(exist);
        reservation.requestQuote();

        attemptHoldWithExpiredQuote(reservation);
        reservationSteps.quoteAndHold(reservation);
        panel.shouldHave(text("Your dates are held"));
    }

    private ReservationPanel requestQuoteAsRenter(String listing, LocalDate checkIn, LocalDate checkOut) {
        authentication.signIn(deployment.renter.username(), deployment.renter.password());
        listingPage.openStay(listing, checkIn, checkOut);
        var reservation = listingPage.reservation();
        reservation.requestQuote();
        return reservation;
    }

    private void attemptHoldWithExpiredQuote(ReservationPanel reservation) {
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
            reservation.holdDates();
            reservation.root().shouldHave(text("This quote is no longer available"));
            reservation.holdButton().shouldNot(exist);
            network.removeIntercept(intercept);
        }
        assertThat(expired).isTrue();
    }

    @Test(groups = "smoke")
    public void renterCanRevealConfirmedAddressUntilCancellation() {
        String title = "Browser smoke studio " + UUID.randomUUID();
        String address = "Fictional 7, Warsaw";
        String listingId = fixtures.publishedListing(title, address);
        String listingPath = "/listings/" + listingId;
        LocalDate checkIn = LocalDate.now().plusDays(14);

        authentication.signIn(deployment.renter.username(), deployment.renter.password());
        listingPage.open(listingPath + "?checkIn=" + checkIn + "&checkOut=" + checkIn.plusDays(2));
        listingPage.heading().shouldHave(exactText(title));
        listingPage.body().shouldNotHave(text(address));
        var reservation = listingPage.reservation();
        reservationSteps.quoteAndHold(reservation);
        String expiry = verifyHoldAfterRefresh(reservation, listingId, checkIn);

        String otherListing = fixtures.publishedListing("Other held rental " + UUID.randomUUID(), "Fictional 8, Warsaw");
        fixtures.holdStay(deployment.signIn(deployment.renter), otherListing, checkIn, checkIn.plusDays(2));

        paySelectedHold(reservation, listingPath, title, otherListing, expiry);

        var booking = trips.booking(title);
        booking.showAddress();
        booking.root().shouldHave(text(address));

        booking.hideAddress();
        trips.body().shouldNotHave(text(address));
        booking.showAddress();
        booking.root().shouldHave(text(address));

        cancelAfterDismissingDialog(booking);
        booking.root().shouldHave(text("Cancelled"));
        trips.body().shouldNotHave(text(address));
        booking.showAddressButton().shouldNot(exist);
        booking.hideAddressButton().shouldNot(exist);
    }

    private String verifyHoldAfterRefresh(ReservationPanel reservation, String listingId, LocalDate checkIn) {
        var panel = reservation.root().shouldHave(text("Your dates are held"));
        String heldUntil = reservation.expiryTime().getAttribute("datetime");
        browser.refresh();
        panel.shouldHave(text("Your dates are held"));
        assertThat(reservation.expiryTime().getAttribute("datetime")).isEqualTo(heldUntil);
        String heldUntilLabel = reservation.expiryTime().getText();
        listingPage.openStay(listingId.toUpperCase(java.util.Locale.ROOT), checkIn, checkIn.plusDays(2));
        panel.shouldHave(text("Your dates are held"));
        reservation.quoteButton().shouldNot(exist);
        return heldUntilLabel;
    }

    private void paySelectedHold(ReservationPanel reservation, String listingPath, String title,
                                 String otherListing, String heldUntilLabel) {
        reservation.continueToCheckout();
        trips.selectedReservationHeading().shouldHave(exactText("Selected reservation"));
        assertThat(browser.getWebDriver().getCurrentUrl()).contains("/trips?hold=");
        var selected = trips.reservation(listingPath);
        selected.root().shouldHave(text(title), text("Warsaw time"));
        selected.expiryTime().shouldHave(exactText(heldUntilLabel));
        browser.refresh();
        selected.root().shouldHave(text(title));
        trips.reservation("/listings/" + otherListing).root().shouldNot(exist);
        selected.payWithDemoFunds();
    }

    private void cancelAfterDismissingDialog(TripsPage.BookingCard booking) {
        booking.cancelBooking();
        var dialog = trips.cancellationDialog();
        dialog.root().shouldHave(text("Cancel booking?"), text("500.00"), text("No real money was charged"));
        dialog.keepBooking();
        booking.root().shouldHave(text("Confirmed"));
        booking.cancelBooking();
        dialog.confirmCancellation();
    }

}
