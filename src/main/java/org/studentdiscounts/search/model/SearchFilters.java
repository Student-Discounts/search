package org.studentdiscounts.search.model;

public record SearchFilters(
        String q,
        String city,
        String categoryCode,
        String discountType,
        RadiusFilter radius
) {
    public record RadiusFilter(Location center, int radiusMeters) {
    }
}
