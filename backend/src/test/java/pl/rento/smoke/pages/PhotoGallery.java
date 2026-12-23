package pl.rento.smoke.pages;

import com.codeborne.selenide.SelenideElement;

import static com.codeborne.selenide.Condition.exactText;

public record PhotoGallery(SelenideElement root) {
    public SelenideElement currentPhoto() {
        return root.$("img");
    }

    public SelenideElement photo(String title, int number) {
        return root.$("img[alt='" + title + ", photo " + number + "']");
    }

    public void nextPhoto() {
        root.$$("button").findBy(exactText("Next photo")).click();
    }

    public void previousPhoto() {
        root.$$("button").findBy(exactText("Previous photo")).click();
    }
}
