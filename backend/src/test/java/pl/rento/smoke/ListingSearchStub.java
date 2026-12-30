package pl.rento.smoke;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

import com.codeborne.selenide.SelenideDriver;
import org.openqa.selenium.bidi.BiDiException;
import org.openqa.selenium.bidi.module.Network;
import org.openqa.selenium.bidi.network.AddInterceptParameters;
import org.openqa.selenium.bidi.network.BytesValue;
import org.openqa.selenium.bidi.network.ContinueRequestParameters;
import org.openqa.selenium.bidi.network.Header;
import org.openqa.selenium.bidi.network.InterceptPhase;
import org.openqa.selenium.bidi.network.ProvideResponseParameters;
import org.openqa.selenium.bidi.network.UrlPattern;
import org.slf4j.LoggerFactory;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

final class ListingSearchStub implements AutoCloseable {
    private final SelenideDriver browser;
    private final Network network;
    private final CompletableFuture<String> held = new CompletableFuture<>();
    private final CompletableFuture<String> outcome = new CompletableFuture<>();
    private volatile BiConsumer<String, String> route;

    ListingSearchStub(SelenideDriver browser) {
        this.browser = browser;
        network = new Network(browser.getAndCheckWebDriver());
        route = (id, url) -> network.continueRequest(new ContinueRequestParameters(id));
        network.onFetchError(event -> {
            if (event.getRequest().getRequestId().equals(held.getNow(null))) {
                String error = event.getErrorText();
                outcome.complete(switch (error) {
                    case "net::ERR_ABORTED", "\"net::ERR_ABORTED\"" -> "cancelled";
                    default -> error;
                });
            }
        });
        network.onResponseCompleted(event -> {
            if (event.getRequest().getRequestId().equals(held.getNow(null))) {
                outcome.complete("HTTP " + event.getResponseData().getStatus());
            }
        });
        network.onBeforeRequestSent(event -> {
            if (!event.isBlocked()) return;
            var request = event.getRequest();
            route.accept(request.getRequestId(), request.getUrl());
        });
        network.addIntercept(new AddInterceptParameters(InterceptPhase.BEFORE_REQUEST_SENT)
                .urlPattern(new UrlPattern().pathname("/api/listings")));
    }

    void delayNextViewport() {
        route = (id, url) -> {
            if (!held.complete(id)) respond(id, listing("Latest viewport listing", false));
        };
    }

    void delaySecondPage(boolean withMap) {
        route = (id, url) -> {
            if (url.contains("minGuests=4")) {
                respond(id, listing("Group rental", false));
            } else if (url.contains("checkIn=")) {
                respond(id, listing("Dated viewport listing", false));
            } else if (url.contains("cursor=page-two")) {
                if (!held.complete(id)) respond(id, listing("Obsolete card page", false));
            } else if (withMap && !url.contains("zoom=")) {
                // Map startup replaces the default bounds. Only the initialized viewport is pageable.
                respond(id, listing("Initial bounds", false));
            } else {
                respond(id, listing("First page listing", true));
            }
        };
    }

    void keepNextPageInFlight() {
        // Simulate a transport that cannot stop page two once sent. Keep the client's
        // normal cancellation handling and restore open as soon as the request starts.
        browser.executeJavaScript("""
                const open = XMLHttpRequest.prototype.open;
                XMLHttpRequest.prototype.open = function(method, url, ...options) {
                    const target = new URL(url, location.href);
                    if (target.pathname === '/api/listings' && target.searchParams.get('cursor') === 'page-two') {
                        XMLHttpRequest.prototype.open = open;
                        this.abort = () => {};
                    }
                    return open.call(this, method, url, ...options);
                };
                """);
    }

    void awaitRequest(String description) {
        assertThat(held).as(description).succeedsWithin(10, TimeUnit.SECONDS);
    }

    void deliver(String title) {
        assertThat(release(title)).as("Late response for %s", title).isEqualTo("HTTP 200");
    }

    String release(String title) {
        assertThat(held).as("Request to release for %s", title).isCompleted();
        if (!outcome.isDone()) respond(held.join(), listing(title, false));
        assertThat(outcome).as("Network outcome for %s", title).succeedsWithin(10, TimeUnit.SECONDS);
        String result = outcome.join();
        LoggerFactory.getLogger(ListingSearchStub.class).info("Listing search for {} — {}", title, result);
        assertThat(result).as(title).isIn("cancelled", "HTTP 200");
        if (result.equals("HTTP 200")) {
            // Give the client a render cycle to apply the response before checking for stale UI.
            browser.executeAsyncJavaScript("""
                    const done = arguments[0];
                    requestAnimationFrame(() => requestAnimationFrame(() => done()));
                    """);
        }
        return result;
    }

    void unavailable() {
        route = (id, url) -> respond(id, new Reply(503, "{}"));
    }

    void empty() {
        route = (id, url) -> respond(id, new Reply(200, """
                {"listings":[],"truncated":false,"total":0,"features":[],"nextCursor":null}
                """));
    }

    void available(String title) {
        route = (id, url) -> respond(id, listing(title, false));
    }

    private void respond(String request, Reply reply) {
        try {
            network.provideResponse(new ProvideResponseParameters(request).statusCode(reply.status())
                    .headers(List.of(new Header("Content-Type", new BytesValue(BytesValue.Type.STRING, "application/json"))))
                    .body(new BytesValue(BytesValue.Type.STRING, reply.body())));
        } catch (BiDiException aborted) {
            // A superseded search may already be gone. The held request still needs a terminal event.
            if (!aborted.getMessage().contains("no such request")) throw aborted;
        }
    }

    private Reply listing(String title, boolean more) {
        var id = UUID.nameUUIDFromBytes(title.getBytes(UTF_8));
        return new Reply(200, """
                {"listings":[{"id":"%1$s","title":"%2$s","longitude":21.025,"latitude":52.23,
                  "maxGuests":4,"coverPhoto":null,"price":null}],
                 "truncated":%3$b,"total":%4$d,"nextCursor":%5$s,
                 "features":[{"id":"%1$s","kind":"point","count":1,"title":"%2$s","longitude":21.025,"latitude":52.23}]}
                """.formatted(id, title, more, more ? 101 : 1, more ? "\"page-two\"" : "null"));
    }

    private record Reply(int status, String body) {}

    @Override
    public void close() {
        network.close();
    }
}
