package pl.rento.owner;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "listing_units")
class ListingUnit {
    @Id
    @Column(name = "listing_id")
    private UUID listingId;

    protected ListingUnit() {}

    ListingUnit(UUID listingId) {
        this.listingId = listingId;
    }
}
