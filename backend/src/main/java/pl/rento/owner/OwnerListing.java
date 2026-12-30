package pl.rento.owner;

import java.util.UUID;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import org.locationtech.jts.geom.Point;

@Entity
@Table(name = "listings")
class OwnerListing {
    enum Status { DRAFT, PUBLISHED }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "owner_username", updatable = false)
    private String ownerUsername;

    // The listing lock serializes changes to this row, its unit and its photos.
    // An entity-only version would miss rate and photo writes in other tables.
    @Column(nullable = false)
    private long revision;

    @Column(nullable = false)
    private String title;

    private String description;

    @Column(name = "max_guests")
    private Integer maxGuests;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    @Column(name = "public_location", columnDefinition = "geometry(Point, 4326)")
    private Point publicLocation;

    @Column(name = "private_address")
    private String privateAddress;

    @Column(name = "exact_location", columnDefinition = "geometry(Point, 4326)")
    private Point exactLocation;

    @OneToOne(mappedBy = "listing", fetch = FetchType.LAZY, optional = false, cascade = CascadeType.PERSIST)
    private ListingUnit unit;

    protected OwnerListing() {}

    OwnerListing(String ownerUsername) {
        this.ownerUsername = ownerUsername;
        this.status = Status.DRAFT;
        this.unit = new ListingUnit(this);
    }

    void replaceDetails(String title, String description, Integer maxGuests, Point publicLocation) {
        this.title = title;
        this.description = description;
        this.maxGuests = maxGuests;
        this.publicLocation = publicLocation;
    }

    void replacePrivateLocation(String address, Point location) {
        this.privateAddress = address;
        this.exactLocation = location;
    }

    void setPublished(boolean published) {
        this.status = published ? Status.PUBLISHED : Status.DRAFT;
    }

    void advanceRevision() { revision++; }
    long getRevision() { return revision; }
    UUID getId() { return id; }
    String getTitle() { return title; }
    String getDescription() { return description; }
    Integer getMaxGuests() { return maxGuests; }
    Status getStatus() { return status; }
    Point getPublicLocation() { return publicLocation; }
    String getPrivateAddress() { return privateAddress; }
    Point getExactLocation() { return exactLocation; }
    ListingUnit getUnit() { return unit; }
}
