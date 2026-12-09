package org.studentdiscounts.search.dto.request;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.studentdiscounts.search.model.DiscountType;

import java.util.Arrays;

public record SearchFiltersRequestDto(
        String q,
        String city,
        String categoryCode,
        String discountType,
        Double lat,
        Double lon,
        @Min(value = 1, message = "radiusMeters must be at least {value}")
        @Max(value = 50_000, message = "radiusMeters must be at most {value}")
        Integer radiusMeters
) {
    @AssertTrue(message = "Unknown discount type")
    public boolean isDiscountTypeValid() {
        return discountType == null || Arrays.stream(DiscountType.values())
                .anyMatch(type -> type.name().equals(discountType));
    }

    @AssertTrue(message = "Provide valid lat, lon and radiusMeters together")
    public boolean isRadiusFilterValid() {
        if (lat == null && lon == null && radiusMeters == null) {
            return true;
        }

        return lat != null && lon != null && radiusMeters != null
                && Double.isFinite(lat) && lat >= -90 && lat <= 90
                && Double.isFinite(lon) && lon >= -180 && lon <= 180;
    }
}
