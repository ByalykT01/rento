package pl.rento.smoke;

import java.io.IOException;

import com.codeborne.selenide.SelenideDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.BeforeMethod;
import pl.rento.smoke.framework.BrowserConfiguration;

import static pl.rento.smoke.SmokeDeployment.BASE_URL;

public abstract class BrowserScenario {
    protected final SelenideDriver browser = new SelenideDriver(BrowserConfiguration.chrome(BASE_URL, "1440x1000", 10_000)
            .browserCapabilities(new ChromeOptions()
                    .addArguments("--enable-unsafe-swiftshader")
                    .enableBiDi()));
    protected SmokeDeployment deployment;
    protected BrowserFixtures fixtures;

    @BeforeClass(alwaysRun = true)
    public void loadDemoSettings() throws IOException {
        deployment = new SmokeDeployment();
    }

    @BeforeMethod(alwaysRun = true)
    public void prepareFixtures() {
        fixtures = new BrowserFixtures(deployment);
    }

    @AfterMethod(alwaysRun = true)
    public void closeBrowser() {
        try {
            browser.close();
        } finally {
            if (fixtures != null) fixtures.close();
        }
    }
}
