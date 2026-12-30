package pl.rento.discovery;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import pl.rento.inventory.StayDates;
import pl.rento.inventory.StayAdmission;
import pl.rento.inventory.StayPrice;
import pl.rento.inventory.StayPricing;

@RestController
class ListingStayEstimateController {
    private final StayPricing pricing;

    ListingStayEstimateController(StayPricing pricing) {
        this.pricing = pricing;
    }

    @GetMapping("/api/listings/{id}/stay-estimate")
    ResponseEntity<StayPrice> estimate(
            @PathVariable UUID id,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkIn,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkOut) {
        var dates = new StayDates(checkIn, checkOut);
        StayAdmission.requireBookable(dates);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(pricing.forAvailableStay(id, dates));
    }
}
