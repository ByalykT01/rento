package pl.rento.smoke.framework;

import com.codeborne.selenide.SelenideConfig;

public final class BrowserConfiguration {
    private BrowserConfiguration() {}

    public static SelenideConfig chrome(String url, String size, long timeout) {
        return new SelenideConfig().baseUrl(url).browser("chrome").headless(true)
                .browserSize(size).timeout(timeout)
                .reportsFolder("target/selenide").downloadsFolder("target/selenide/downloads");
    }
}
