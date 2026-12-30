package pl.rento.inventory;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Ordered, consecutive runs of the same price, starting at check-in. */
public record StayPrice(String currency, List<RatePeriod> breakdown) {
    public StayPrice {
        breakdown = List.copyOf(breakdown);
        if (!"PLN".equals(currency) || breakdown.isEmpty()) throw new IllegalArgumentException("Invalid stay price");
        int previous = 0;
        for (var period : breakdown) {
            if (previous == period.nightlyRateGrosz()) throw new IllegalArgumentException("Combine adjacent equal rates");
            previous = period.nightlyRateGrosz();
        }
    }

    public record RatePeriod(long nights, int nightlyRateGrosz) {
        public RatePeriod {
            if (nights < 1 || nightlyRateGrosz < 1) throw new IllegalArgumentException("Invalid rate period");
        }
    }

    public static StayPrice flat(StayDates dates, int rate) {
        return new StayPrice("PLN", List.of(new RatePeriod(dates.nights(), rate)));
    }

    /** Verify a stored or calculated agreement against the dates and independent SQL amount. */
    public static StayPrice checked(StayDates dates, String currency, long totalGrosz, List<RatePeriod> periods) {
        var price = new StayPrice(currency, periods);
        if (price.nights() != dates.nights() || price.totalGrosz() != totalGrosz) {
            throw new IllegalStateException("Stay price disagrees with its terms");
        }
        return price;
    }

    @JsonProperty
    public long nights() {
        return breakdown.stream().mapToLong(RatePeriod::nights).reduce(0L, Math::addExact);
    }

    @JsonProperty
    public long totalGrosz() {
        return breakdown.stream().mapToLong(p -> Math.multiplyExact(p.nights(), p.nightlyRateGrosz()))
                .reduce(0L, Math::addExact);
    }

    @JsonProperty
    public Integer nightlyRateGrosz() {
        return breakdown.size() == 1 ? breakdown.getFirst().nightlyRateGrosz() : null;
    }
}
