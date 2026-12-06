package org.studentdiscounts.search.service;

import org.studentdiscounts.search.dto.request.MapSearchRequestDto;
import org.studentdiscounts.search.dto.request.SearchFiltersRequestDto;
import org.studentdiscounts.search.dto.response.MapMarkersResponseDto;
import org.studentdiscounts.search.dto.response.PlaceWithOffersResponseDto;

import java.util.List;

public interface SearchService {

    List<PlaceWithOffersResponseDto> getPlacesWithOffers(SearchFiltersRequestDto filtersRequestDto, int limit, int offset);
    MapMarkersResponseDto getMapMarkers(MapSearchRequestDto request);
}
