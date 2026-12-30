package pl.rento.owner;

import java.math.BigDecimal;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.PrecisionModel;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.server.ResponseStatusException;

@Service
@Profile({"local-owner", "private-staging"})
class OwnerListingsService {
    private static final GeometryFactory WGS84 = new GeometryFactory(new PrecisionModel(), 4326);

    private final OwnerListingRepository listings;
    private final JdbcClient jdbc;

    private final ApplicationEventPublisher events;

    OwnerListingsService(OwnerListingRepository listings, JdbcClient jdbc, ApplicationEventPublisher events) {
        this.listings = listings;
        this.jdbc = jdbc;
        this.events = events;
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
    public Listing edit(String owner, UUID id, Draft draft, Long expectedRevision) {
        OwnerListing listing = lockRevision(owner, id, expectedRevision);
        if (listing.getStatus() != OwnerListing.Status.DRAFT) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Draft unavailable");
        }
        Draft validated = draft.validated();
        var current = Listing.from(listing).privateLocation();
        var requested = validated.privateLocation();
        if (requested != null) {
            var next = requested.address() == null ? null : requested;
            if (!Objects.equals(current, next) && hasActiveStay(id)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "The private location is in use by an active booking");
            }
        }
        validated.applyTo(listing);
        listing.advanceRevision();
        return Listing.from(listing);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public OwnerListing lockRevision(String owner, UUID id, Long expectedRevision) {
        if (expectedRevision == null || expectedRevision < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Expected listing revision is required");
        }
        OwnerListing listing = listings.findByIdAndOwnerUsername(id, owner)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Listing unavailable"));
        if (listing.getRevision() != expectedRevision) {
            var problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                    "This listing changed. Review the latest version before trying again.");
            problem.setType(URI.create("https://github.com/ByalykT01/rento#listing-changed"));
            problem.setTitle("Listing changed");
            throw new ErrorResponseException(HttpStatus.CONFLICT, problem, null);
        }
        return listing;
    }

    private boolean hasActiveStay(UUID id) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM reservation_holds WHERE unit_id = ? AND (
                    booking_status = 'CAPTURE_PENDING'
                    OR (booking_status = 'HELD' AND expires_at > statement_timestamp())
                    OR (booking_status = 'CONFIRMED'
                        AND check_out > (statement_timestamp() AT TIME ZONE 'Europe/Warsaw')::date)
                ))
                """).param(id).query(Boolean.class).single();
    }

    @Transactional
    public Listing setPublication(String owner, UUID id, boolean published, Long expectedRevision) {
        OwnerListing listing = lockRevision(owner, id, expectedRevision);
        if (published && listing.getPublicLocation() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A public location is required to publish");
        }
        if ((listing.getStatus() == OwnerListing.Status.PUBLISHED) != published) {
            listing.setPublished(published);
            listing.advanceRevision();
            events.publishEvent(new ListingPublicationChanged());
        }
        return Listing.from(listing);
    }

    record Draft(String title, String description, Integer maxGuests, Double longitude, Double latitude,
                 BigDecimal nightlyRatePln, PrivateLocation privateLocation) {
        Draft validated() {
            String trimmedTitle = title == null ? "" : title.strip();
            String trimmedDescription = description == null ? null : description.strip();
            if (trimmedTitle.isEmpty() || trimmedTitle.length() > 120
                    || (trimmedDescription != null && trimmedDescription.length() > 4000)
                    || (maxGuests != null && maxGuests < 1)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid listing details");
            }
            if ((longitude != null || latitude != null)
                    && !coordinatesValid(longitude, latitude)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid public location");
            }
            return new Draft(trimmedTitle, trimmedDescription, maxGuests, longitude, latitude, nightlyRatePln,
                    privateLocation == null ? null : privateLocation.validated());
        }

        void applyTo(OwnerListing listing) {
            Integer rate = nightlyRatePln == null ? null : requireNightlyRate(nightlyRatePln);
            if (privateLocation != null) {
                listing.replacePrivateLocation(privateLocation.address(), privateLocation.longitude() == null
                        ? null : point(privateLocation.longitude(), privateLocation.latitude()));
            }
            Point exact = listing.getExactLocation();
            Point location = exact == null
                    ? (longitude == null ? null : point(longitude, latitude))
                    : point(cellCenter(exact.getX(), 180), cellCenter(exact.getY(), 90));
            listing.replaceDetails(title, description, maxGuests, location);
            listing.getUnit().setNightlyRateGrosz(rate);
        }
    }

    static int requireNightlyRate(BigDecimal pln) {
        if (pln == null || pln.signum() <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Nightly rate must be positive");
        }
        try {
            return pln.scaleByPowerOfTen(2).intValueExact();
        } catch (ArithmeticException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid nightly rate", exception);
        }
    }

    record PrivateLocation(String address, Double longitude, Double latitude) {
        PrivateLocation validated() {
            if (address == null && longitude == null && latitude == null) return this;
            if (address == null || address.isBlank() || address.strip().length() > 300
                    || !coordinatesValid(longitude, latitude)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Provide a private address and both exact coordinates");
            }
            return new PrivateLocation(address.strip(), longitude, latitude);
        }
    }

    private static Point point(double longitude, double latitude) {
        return WGS84.createPoint(new Coordinate(longitude, latitude));
    }

    private static boolean coordinatesValid(Double longitude, Double latitude) {
        return longitude != null && latitude != null && longitude >= -180 && longitude <= 180
                && latitude >= -90 && latitude <= 90;
    }

    // Publish the center of the containing 0.005-degree cell.
    private static double cellCenter(double coordinate, int limit) {
        return (Math.min(Math.floor(coordinate * 200), limit * 200 - 1) + 0.5) / 200;
    }

    record Listing(UUID id, long revision, String title, String description, Integer maxGuests, OwnerListing.Status status,
                   Double longitude, Double latitude, BigDecimal nightlyRatePln, PrivateLocation privateLocation) {
        static Listing from(OwnerListing listing) {
            Point location = listing.getPublicLocation();
            Point exact = listing.getExactLocation();
            Integer rate = listing.getUnit().getNightlyRateGrosz();
            return new Listing(listing.getId(), listing.getRevision(), listing.getTitle(), listing.getDescription(), listing.getMaxGuests(),
                    listing.getStatus(), location == null ? null : location.getX(),
                    location == null ? null : location.getY(), rate == null ? null : BigDecimal.valueOf(rate, 2),
                    exact == null ? null : new PrivateLocation(listing.getPrivateAddress(), exact.getX(), exact.getY()));
        }
    }
}
