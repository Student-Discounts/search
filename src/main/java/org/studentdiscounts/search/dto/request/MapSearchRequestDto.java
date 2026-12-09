package org.studentdiscounts.search.dto.request;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.studentdiscounts.search.model.DiscountType;

import java.util.Arrays;

public record MapSearchRequestDto(
        @NotNull(message = "west is required")
        Double west,
        @NotNull(message = "east is required")
        Double east,
        @NotNull(message = "south is required")
        Double south,
        @NotNull(message = "north is required")
        Double north,
        @NotNull(message = "zoom is required")
        @Min(value = 0, message = "zoom must be at least {value}")
        @Max(value = 22, message = "zoom must be at most {value}")
        Integer zoom,
        @NotNull(message = "markerLimit is required")
        @Min(value = 1, message = "markerLimit must be at least {value}")
        @Max(value = 200, message = "markerLimit must be at most {value}")
        Integer markerLimit,

        String q,
        String city,
        String categoryCode,
        String discountType
) {

    @AssertTrue(message = "Map bounds are invalid or exceed 60° longitude by 30° latitude")
    public boolean isBoundsValid() {
        if (west == null || south == null || east == null || north == null) {
            return true;
        }

        return west >= -180 && west < east && east <= 180
                && south >= -90 && south < north && north <= 90
                && east - west <= 60
                && north - south <= 30;
    }

    @AssertTrue(message = "Unknown discount type")
    public boolean isDiscountTypeValid() {
        return discountType == null || Arrays.stream(DiscountType.values())
                .anyMatch(type -> type.name().equals(discountType));
    }
}
