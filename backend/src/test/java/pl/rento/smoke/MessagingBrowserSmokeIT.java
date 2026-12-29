package pl.rento.smoke;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;

import org.openqa.selenium.Dimension;
import org.openqa.selenium.WindowType;
import org.openqa.selenium.bidi.module.Network;
import org.openqa.selenium.bidi.network.AddInterceptParameters;
import org.openqa.selenium.bidi.network.ContinueRequestParameters;
import org.openqa.selenium.bidi.network.InterceptPhase;
import org.openqa.selenium.bidi.network.UrlPattern;
import org.openqa.selenium.chromium.HasCdp;
import org.testng.annotations.Test;
import pl.rento.smoke.pages.LogoutPage;
import pl.rento.smoke.pages.MessagesPage;
import pl.rento.smoke.steps.AuthenticationSteps;

import static com.codeborne.selenide.Condition.exactText;
import static com.codeborne.selenide.Condition.matchText;
import static com.codeborne.selenide.Condition.text;
import static com.codeborne.selenide.Condition.visible;
import static com.codeborne.selenide.CollectionCondition.exactTexts;
import static org.assertj.core.api.Assertions.assertThat;

public class MessagingBrowserSmokeIT extends BrowserScenario {
    private final AuthenticationSteps authentication = new AuthenticationSteps(browser);
    private final LogoutPage logout = new LogoutPage(browser);
    private final MessagesPage messagesPage = new MessagesPage(browser);

    @Test(groups = "smoke")
    public void mobileBackRestoresInboxAndForwardReopensTheThread() {
        var sender = deployment.signIn(deployment.renter);
        String title = "Mobile inbox " + UUID.randomUUID();
        String listing = fixtures.publishedListing(title, "Fictional 11, Warsaw");
        String conversation = fixtures.conversation(sender, listing);
        fixtures.sendMessage(sender, conversation, "Mobile reply");

        authentication.signIn(deployment.renter.username(), deployment.renter.password());
        browser.getWebDriver().manage().window().setSize(new Dimension(390, 844));
        browser.open("/messages");
        var row = messagesPage.conversation(title);
        row.shouldBe(visible).click();
        messagesPage.history().shouldHave(text("Mobile reply"));
        row.shouldNotBe(visible);
        browser.back();
        row.shouldBe(visible);
        browser.forward();
        messagesPage.history().shouldHave(text("Mobile reply"));
        messagesPage.allConversations().shouldBe(visible).click();
        row.shouldBe(visible);
    }

    @Test(groups = "smoke")
    public void longConversationLoadsRecentMessagesAndCanReadOlderOnes() {
        var sender = deployment.signIn(deployment.renter);
        String title = "Message history smoke listing " + UUID.randomUUID();
        String listingId = fixtures.publishedListing(title, "Fictional 11, Warsaw");
        String conversation = fixtures.conversation(sender, listingId);
        for (int i = 1; i <= 51; i++) {
            fixtures.sendMessage(sender, conversation, "History entry #" + i);
        }

        authentication.signIn(deployment.renter.username(), deployment.renter.password());
        messagesPage.openConversation(conversation);
        var history = messagesPage.history();
        history.shouldHave(text("History entry #51"));
        messagesPage.firstMessage().shouldHave(exactText("History entry #2"));
        messagesPage.loadOlderMessages();
        messagesPage.firstMessage().shouldHave(exactText("History entry #1"));
    }

    @Test(groups = "smoke")
    public void openConversationCatchesUpAcrossPagesAfterReconnect() {
        var sender = deployment.signIn(deployment.renter);
        String listing = fixtures.publishedListing("Reconnect smoke " + UUID.randomUUID(), "Fictional 11, Warsaw");
        String conversation = fixtures.conversation(sender, listing);
        var messages = IntStream.rangeClosed(0, 101).mapToObj(index -> "Reconnect entry #" + index).toList();
        fixtures.sendMessage(sender, conversation, messages.getFirst());

        authentication.signIn(deployment.owner.username(), deployment.owner.password());
        messagesPage.openConversation(conversation);
        var history = messagesPage.messages();
        history.shouldHave(exactTexts(messages.getFirst()));

        sendWhileDisconnected(sender, conversation, messages);
        browser.refresh();
        history.shouldHave(exactTexts(messages.subList(52, 102).toArray(String[]::new)));
    }

    @Test(groups = "smoke")
    public void failedReadCanBeRetriedAndUpdatesBothTabs() {
        var sender = deployment.signIn(deployment.renter);
        String listing = fixtures.publishedListing("Read receipt smoke " + UUID.randomUUID(), "Fictional 11, Warsaw");
        String conversation = fixtures.conversation(sender, listing);
        fixtures.sendMessage(sender, conversation, "Unread message");

        authentication.signIn(deployment.owner.username(), deployment.owner.password());
        messagesPage.openConversation(conversation);
        var inbox = messagesPage.selectedConversation();
        var unreadMarker = matchText(".* · Unread$");
        inbox.shouldHave(unreadMarker);
        failReadAcknowledgement(conversation);
        inbox.shouldHave(unreadMarker);

        var driver = browser.getWebDriver();
        String original = driver.getWindowHandle();
        driver.switchTo().newWindow(WindowType.TAB);
        String otherTab = driver.getWindowHandle();
        messagesPage.openConversation(conversation);
        inbox.shouldHave(unreadMarker);
        driver.switchTo().window(original);
        messagesPage.markAsRead();
        inbox.shouldBe(visible).shouldNotHave(unreadMarker);
        driver.switchTo().window(otherTab);
        inbox.shouldBe(visible).shouldNotHave(unreadMarker);

        logout.signOut();
        authentication.signIn(deployment.renter.username(), deployment.renter.password());
        messagesPage.openConversation(conversation);
        inbox.shouldBe(visible).shouldNotHave(unreadMarker);
        messagesPage.firstSender().shouldHave(exactText("You"));
    }

    private void sendWhileDisconnected(SmokeDeployment.Session sender, String conversation, List<String> messages) {
        var interrupted = new AtomicBoolean();
        try (var network = new Network(browser.getWebDriver())) {
            String intercept = interruptCatchUp(network, conversation, interrupted);
            setBrowserOffline(true);
            try {
                assertThat(browser.<Boolean>executeJavaScript("return navigator.onLine")).isFalse();
                UUID retryId = UUID.randomUUID();
                fixtures.sendMessage(sender, conversation, messages.get(1), retryId);
                fixtures.sendMessage(sender, conversation, messages.get(1), retryId);
                messages.subList(2, messages.size()).forEach(message -> fixtures.sendMessage(sender, conversation, message));
            } finally {
                setBrowserOffline(false);
            }
            messagesPage.messages().shouldHave(exactTexts(messages.toArray(String[]::new)));
            assertThat(interrupted).isTrue();
            network.removeIntercept(intercept);
        }
    }

    private String interruptCatchUp(Network network, String conversation, AtomicBoolean interrupted) {
        network.onBeforeRequestSent(event -> {
            if (!event.isBlocked()) return;
            String request = event.getRequest().getRequestId();
            if (event.getRequest().getUrl().endsWith("?after=51") && interrupted.compareAndSet(false, true)) {
                network.failRequest(request);
            } else {
                network.continueRequest(new ContinueRequestParameters(request));
            }
        });
        return network.addIntercept(new AddInterceptParameters(InterceptPhase.BEFORE_REQUEST_SENT)
                .urlPattern(new UrlPattern().pathname("/api/conversations/" + conversation + "/messages")));
    }

    private void failReadAcknowledgement(String conversation) {
        try (var network = new Network(browser.getWebDriver())) {
            network.onBeforeRequestSent(event -> {
                if (event.isBlocked()) network.failRequest(event.getRequest().getRequestId());
            });
            String intercept = network.addIntercept(new AddInterceptParameters(InterceptPhase.BEFORE_REQUEST_SENT)
                    .urlPattern(new UrlPattern().pathname("/api/conversations/" + conversation + "/read")));
            messagesPage.markAsRead();
            messagesPage.content().shouldHave(text("Could not mark messages as read."));
            network.removeIntercept(intercept);
        }
    }

    private void setBrowserOffline(boolean offline) {
        var chrome = (HasCdp) browser.getWebDriver();
        chrome.executeCdpCommand("Network.emulateNetworkConditions", Map.of(
                "offline", offline, "latency", 0, "downloadThroughput", -1, "uploadThroughput", -1));
    }
}
