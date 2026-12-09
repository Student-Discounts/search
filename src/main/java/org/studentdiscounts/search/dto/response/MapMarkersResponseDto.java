package org.studentdiscounts.search.dto.response;

import java.util.List;
import java.util.UUID;

public record MapMarkersResponseDto(
        List<MapPlaceResponseDto> places,
        List<MapClusterResponseDto> clusters
) {
    public record MapPlaceResponseDto(
            UUID placeId,
            String name,
            double latitude,
            double longitude
    ){}

    public record MapClusterResponseDto(
            double latitude,
            double longitude,
            long count)
    {}
}
