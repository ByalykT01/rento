package pl.rento.smoke;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.util.UUID;

import javax.imageio.ImageIO;

import org.testng.annotations.Test;
import pl.rento.smoke.pages.DiscoveryPage;
import pl.rento.smoke.pages.ListingPage;
import pl.rento.smoke.pages.OwnerListingsPage;
import pl.rento.smoke.steps.AuthenticationSteps;

import static com.codeborne.selenide.Condition.attribute;
import static com.codeborne.selenide.Condition.exactText;
import static com.codeborne.selenide.Condition.exist;
import static com.codeborne.selenide.Condition.image;
import static com.codeborne.selenide.Condition.text;
import static com.codeborne.selenide.Condition.visible;

public class OwnerPhotosSmokeIT extends BrowserScenario {
    private final AuthenticationSteps authentication = new AuthenticationSteps(browser);
    private final ListingPage listingPage = new ListingPage(browser);
    private final OwnerListingsPage ownerListings = new OwnerListingsPage(browser);

    @Test(groups = "smoke")
    public void ownerUploadsPublishesAndRemovesAPhotoInBrowser() throws Exception {
        String title = "Photo smoke " + UUID.randomUUID();
        String listing = fixtures.draft(title, "Fictional 11, Warsaw");
        authentication.signIn(deployment.owner.username(), deployment.owner.password());
        var row = ownerListings.listing(title);
        publishTwoPhotos(row);

        String photoUrl = verifyPublishedGallery(title);
        SmokeDeployment.request().get(photoUrl).then().statusCode(200).contentType("image/jpeg");
        browser.open("/");
        new DiscoveryPage(browser).cover(title).shouldHave(image, attribute("src", photoUrl + "?thumbnail=true"));

        removeBothPhotosAndRepublish(row);
        listingPage.heading().shouldHave(exactText(title));
        listingPage.gallery().root().shouldNot(exist);
        SmokeDeployment.request().get(photoUrl).then().statusCode(404);
        fixtures.unpublish(listing);
        browser.refresh();
        listingPage.heading().shouldHave(exactText("Rental unavailable"));
        listingPage.returnToDiscovery().shouldBe(visible);
    }

    private void publishTwoPhotos(OwnerListingsPage.ListingCard row) throws java.io.IOException {
        var file = Files.createTempFile("rento-photo-test-", ".png");
        try {
            ImageIO.write(new BufferedImage(48, 32, BufferedImage.TYPE_INT_RGB), "png", file.toFile());
            row.managePhotos();
            row.uploadPhoto(file);
            row.photo(1).shouldHave(image);
            row.uploadPhoto(file);
            row.photo(2).shouldHave(image);
            row.publish();
            row.viewListing();
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private String verifyPublishedGallery(String title) {
        var published = listingPage.gallery().currentPhoto().shouldHave(image);
        String photoUrl = published.getAttribute("src");
        var gallery = listingPage.gallery();
        gallery.nextPhoto();
        gallery.photo(title, 2).shouldHave(image);
        gallery.root().shouldHave(text("2 of 2"));
        gallery.previousPhoto();
        gallery.photo(title, 1).shouldHave(image);
        return photoUrl;
    }

    private void removeBothPhotosAndRepublish(OwnerListingsPage.ListingCard row) {
        ownerListings.open();
        row.unpublish();
        row.managePhotos();
        row.removePhoto(2);
        row.photo(2).shouldNot(exist);
        row.removePhoto(1);
        row.root().shouldHave(text("No photos yet."));
        row.publish();
        row.viewListing();
    }

}
