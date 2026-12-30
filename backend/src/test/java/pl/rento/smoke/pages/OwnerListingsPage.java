package pl.rento.smoke.pages;

import java.nio.file.Path;
import java.time.LocalDate;

import com.codeborne.selenide.SelenideDriver;
import com.codeborne.selenide.SelenideElement;

import static com.codeborne.selenide.Condition.exactText;
import static com.codeborne.selenide.Condition.text;
import static com.codeborne.selenide.SetValueOptions.withDate;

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

    public record RateEditor(SelenideElement root) {
        public void addRate(LocalDate start, LocalDate end, String amount) {
            root.$$("button").findBy(exactText("Add rate")).click();
            root.$("input[name=startsOn]").setValue(withDate(start));
            root.$("input[name=endsOn]").setValue(withDate(end));
            root.$("input[name=nightlyRatePln]").setValue(amount);
            root.$$("button").findBy(exactText("Save rate")).click();
            root.shouldHave(text("Rate saved."));
        }

        public void removeRate(LocalDate start) {
            root.$("button[aria-label='Remove rate from " + start + "']").click();
            root.$$("button").findBy(exactText("Confirm removal")).click();
            root.shouldHave(text("Rate removed."));
        }
    }

    public record ListingCard(SelenideElement root) {
        public RateEditor manageRates() {
            button("Manage rates").click();
            return new RateEditor(root.$("[aria-label='Nightly rates']"));
        }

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
