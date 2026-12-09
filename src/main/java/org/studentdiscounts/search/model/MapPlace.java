package org.studentdiscounts.search.model;

import java.util.UUID;

public record MapPlace(
        UUID placeId,
        String name,
        Location location
) {
}
