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
