package pl.rento.owner;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapsId;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;

@Entity
@Table(name = "listing_units")
class ListingUnit {
    @Id
    @Column(name = "listing_id")
    private UUID listingId;

    @MapsId
    @OneToOne(optional = false)
    @JoinColumn(name = "listing_id")
    private OwnerListing listing;

    @Column(name = "nightly_rate_grosz")
    private Integer nightlyRateGrosz;

    protected ListingUnit() {}

    ListingUnit(OwnerListing listing) {
        this.listing = listing;
    }

    Integer getNightlyRateGrosz() { return nightlyRateGrosz; }
    void setNightlyRateGrosz(Integer nightlyRateGrosz) { this.nightlyRateGrosz = nightlyRateGrosz; }
}
