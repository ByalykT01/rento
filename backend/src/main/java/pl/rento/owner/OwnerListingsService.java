package pl.rento.owner;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.PrecisionModel;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Profile("local-owner")
class OwnerListingsService {
    private static final GeometryFactory WGS84 = new GeometryFactory(new PrecisionModel(), 4326);

    private final OwnerListingRepository listings;

    OwnerListingsService(OwnerListingRepository listings) {
        this.listings = listings;
    }

    @Transactional(readOnly = true)
    public List<Listing> list(String owner) {
        return listings.findAllByOwnerUsernameOrderByTitleAscIdAsc(owner).stream()
                .map(Listing::from)
                .toList();
    }

    @Transactional
    public Listing create(String owner, Draft draft) {
        OwnerListing listing = new OwnerListing(owner);
        draft.validated().applyTo(listing);
        return Listing.from(listings.save(listing));
    }

    @Transactional
    public Listing edit(String owner, UUID id, Draft draft) {
        Draft validated = draft.validated();
        OwnerListing listing = listings.findByIdAndOwnerUsername(id, owner)
                .filter(row -> row.getStatus() == OwnerListing.Status.DRAFT)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Draft unavailable"));
        validated.applyTo(listing);
        return Listing.from(listing);
    }

    @Transactional
    public Listing setPublication(String owner, UUID id, boolean published) {
        OwnerListing listing = listings.findByIdAndOwnerUsername(id, owner)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Listing unavailable"));
        if (published && listing.getPublicLocation() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A public location is required to publish");
        }
        listing.setPublished(published);
        return Listing.from(listing);
    }

    record Draft(String title, String description, Integer maxGuests, Double longitude, Double latitude,
                 BigDecimal nightlyRatePln) {
        Draft validated() {
            String trimmedTitle = title == null ? "" : title.strip();
            String trimmedDescription = description == null ? null : description.strip();
            if (trimmedTitle.isEmpty() || trimmedTitle.length() > 120
                    || (trimmedDescription != null && trimmedDescription.length() > 4000)
                    || (maxGuests != null && maxGuests < 1)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid listing details");
            }
            if ((longitude != null || latitude != null)
                    && !(longitude != null && latitude != null && longitude >= -180 && longitude <= 180
                         && latitude >= -90 && latitude <= 90)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid public location");
            }
            return new Draft(trimmedTitle, trimmedDescription, maxGuests, longitude, latitude, nightlyRatePln);
        }

        void applyTo(OwnerListing listing) {
            Integer rate = nightlyRateGrosz();
            Point location = longitude == null ? null : WGS84.createPoint(new Coordinate(longitude, latitude));
            listing.replaceDetails(title, description, maxGuests, location);
            listing.getUnit().setNightlyRateGrosz(rate);
        }

        private Integer nightlyRateGrosz() {
            if (nightlyRatePln == null) {
                return null;
            }
            try {
                int rate = nightlyRatePln.scaleByPowerOfTen(2).intValueExact();
                if (rate > 0) {
                    return rate;
                }
            } catch (ArithmeticException exception) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid nightly rate", exception);
            }
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Nightly rate must be positive");
        }
    }

    record Listing(UUID id, String title, String description, Integer maxGuests, OwnerListing.Status status,
                   Double longitude, Double latitude, BigDecimal nightlyRatePln) {
        static Listing from(OwnerListing listing) {
            Point location = listing.getPublicLocation();
            Integer rate = listing.getUnit().getNightlyRateGrosz();
            return new Listing(listing.getId(), listing.getTitle(), listing.getDescription(), listing.getMaxGuests(),
                    listing.getStatus(), location == null ? null : location.getX(),
                    location == null ? null : location.getY(), rate == null ? null : BigDecimal.valueOf(rate, 2));
        }
    }
}
