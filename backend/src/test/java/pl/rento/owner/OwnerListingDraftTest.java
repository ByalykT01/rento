package pl.rento.owner;

import java.math.BigDecimal;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class OwnerListingDraftTest {
    @Test(groups = {"unit", "regression"})
    public void trimsDetailsAndStoresExactGrosz() {
        var draft = new OwnerListingsService.Draft("  Old Town studio ", "  Near the square  ", 2,
                21.013, 52.249, new BigDecimal("250.01"), null);
        var listing = new OwnerListing("test-owner");

        draft.validated().applyTo(listing);

        assertThat(listing.getTitle()).isEqualTo("Old Town studio");
        assertThat(listing.getDescription()).isEqualTo("Near the square");
        assertThat(listing.getUnit().getNightlyRateGrosz()).isEqualTo(25_001);
        assertThat(listing.getPublicLocation().getX()).isEqualTo(21.013);
        assertThat(listing.getPublicLocation().getY()).isEqualTo(52.249);
    }

    @DataProvider
    public BigDecimal[] invalidRates() {
        return new BigDecimal[]{BigDecimal.ZERO, new BigDecimal("-1.00"), new BigDecimal("250.001"),
                new BigDecimal("21474836.48")};
    }

    @Test(groups = {"unit", "regression"}, dataProvider = "invalidRates")
    public void rejectsRatesThatCannotBeStoredAsPositiveGrosz(BigDecimal rate) {
        var draft = new OwnerListingsService.Draft("Studio", null, 2, null, null, rate, null);

        assertThatThrownBy(() -> draft.validated().applyTo(new OwnerListing("test-owner")))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test(groups = {"unit", "regression"})
    public void publicLocationRequiresBothCoordinates() {
        var draft = new OwnerListingsService.Draft("Studio", null, 2, 21.013, null, null, null);

        assertThatThrownBy(draft::validated).isInstanceOfSatisfying(ResponseStatusException.class, error -> {
            assertThat(error.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(error.getReason()).isEqualTo("Invalid public location");
        });
    }
}
