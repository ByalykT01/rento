package pl.rento.smoke.pages;

import java.nio.file.Path;

import com.codeborne.selenide.SelenideDriver;
import com.codeborne.selenide.SelenideElement;

import static com.codeborne.selenide.Condition.exactText;
import static com.codeborne.selenide.Condition.text;

public record OwnerListingsPage(SelenideDriver browser) {
    public void open() {
        browser.open("/owner");
    }

    public ListingCard listing(String title) {
        return new ListingCard(browser.$$("ul.owner-list > li").findBy(text(title)));
    }

    public PortfolioCalendarPage calendar() {
        browser.$$("main a").findBy(exactText("Portfolio calendar")).click();
        return new PortfolioCalendarPage(browser);
    }

    public DraftEditor edit(String title) {
        listing(title).button("Edit draft").click();
        return new DraftEditor(browser.$("[role='dialog'] form"));
    }

    public record DraftEditor(SelenideElement root) {
        public SelenideElement title() {
            return root.$("input[name=title]");
        }

        public SelenideElement nightlyRate() {
            return root.$("input[name=nightlyRatePln]");
        }

        public void reviewChanges() {
            root.$$("button").findBy(exactText("Review my changes")).click();
        }

        public void save() {
            root.$$("button").findBy(exactText("Save draft")).click();
        }
    }

    public record ListingCard(SelenideElement root) {
        public void managePhotos() {
            button("Manage photos").click();
        }

        public void uploadPhoto(Path file) {
            root.$("input[type=file]").uploadFile(file.toFile());
            button("Upload photo").click();
        }

        public SelenideElement photo(int number) {
            return root.$("img[alt='Photo " + number + "']");
        }

        public void removePhoto(int number) {
            root.$("button[aria-label='Remove photo " + number + "']").click();
        }

        public void publish() {
            button("Publish").click();
        }

        public void unpublish() {
            button("Unpublish").click();
        }

        public void viewListing() {
            root.$$("a").findBy(exactText("View listing")).click();
        }

        private SelenideElement button(String label) {
            return root.$$("button").findBy(exactText(label));
        }
    }
}
