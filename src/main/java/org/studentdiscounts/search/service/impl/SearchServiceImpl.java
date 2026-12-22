package org.studentdiscounts.search.service.impl;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.studentdiscounts.search.cache.RedisSearchCache;
import org.studentdiscounts.search.dto.request.MapSearchRequestDto;
import org.studentdiscounts.search.dto.request.SearchFiltersRequestDto;
import org.studentdiscounts.search.dto.response.MapMarkersResponseDto;
import org.studentdiscounts.search.dto.response.MapMarkersResponseDto.MapPlaceResponseDto;
import org.studentdiscounts.search.dto.response.MapMarkersResponseDto.MapClusterResponseDto;
import org.studentdiscounts.search.dto.response.OfferResponseDto;
import org.studentdiscounts.search.dto.response.PlaceWithOffersResponseDto;
import org.studentdiscounts.search.dto.response.ScheduleGroupDto;
import org.studentdiscounts.search.model.*;
import org.studentdiscounts.search.repository.SearchRepository;
import org.studentdiscounts.search.service.SearchService;

import java.util.List;

@Service
@RequiredArgsConstructor
public class SearchServiceImpl implements SearchService {

    private final SearchRepository searchRepository;
    private final RedisSearchCache searchCache;

    @Override
    public List<PlaceWithOffersResponseDto> getPlacesWithOffers(SearchFiltersRequestDto filtersRequestDto, int limit, int offset) {

        String rawQuery = filtersRequestDto.q();
        String q = normalizeQuery(rawQuery);

        SearchFilters.RadiusFilter radius = filtersRequestDto.radiusMeters() == null
                ? null
                : new SearchFilters.RadiusFilter(
                new Location(filtersRequestDto.lat(), filtersRequestDto.lon()),
                filtersRequestDto.radiusMeters()
        );

        SearchFilters filters = new SearchFilters(q, filtersRequestDto.city(), filtersRequestDto.categoryCode(), filtersRequestDto.discountType(), radius);

        return searchCache.getPlaces(filters, limit, offset, () ->
                searchRepository.findPlacesWithOffers(filters, limit, offset).stream()
                        .map(this::toPlaceResponse)
                        .toList());
    }

    @Override
    public MapMarkersResponseDto getMapMarkers(MapSearchRequestDto mapSearchRequestDto) {

        SearchFilters filters = new SearchFilters(
                normalizeQuery(mapSearchRequestDto.q()),
                mapSearchRequestDto.city(),
                mapSearchRequestDto.categoryCode(),
                mapSearchRequestDto.discountType(),
                null
        );
        MapBounds bounds = new MapBounds(
                mapSearchRequestDto.west(), mapSearchRequestDto.south(), mapSearchRequestDto.east(), mapSearchRequestDto.north()
        );

        int markerLimit = mapSearchRequestDto.markerLimit();
        Integer zoom = mapSearchRequestDto.zoom();

       return searchCache.getMapMarkers(filters, bounds, zoom, markerLimit, () ->
               loadMapMarkers(filters, bounds, zoom, markerLimit));
    }


    private PlaceWithOffersResponseDto toPlaceResponse(SearchPlaceWithOffers placeWithOffers) {
        SearchPlace place = placeWithOffers.place();
        List<OfferResponseDto> offers = placeWithOffers.offers().stream()
                .map(this::toOfferResponse)
                .toList();

        return new PlaceWithOffersResponseDto(
                place.placeId(),
                place.name(),
                place.city(),
                place.addressLine(),
                place.categoryCode(),
                place.categoryName(),
                offers
        );
    }

    private OfferResponseDto toOfferResponse(SearchOffer offer) {
        List<ScheduleGroupDto> schedule = offer.schedule().stream()
                .map(this::toScheduleGroupDto)
                .toList();

        return new OfferResponseDto(
                offer.offerId(),
                offer.discountType().name(),
                offer.discountValue(),
                offer.lastVerifiedAt(),
                offer.validFrom(),
                offer.validUntil(),
                schedule
        );
    }

    private ScheduleGroupDto toScheduleGroupDto(ScheduleGroup group) {
        List<ScheduleGroupDto.IntervalDto> intervals = group.intervals().stream()
                .map(interval -> new ScheduleGroupDto.IntervalDto(
                        interval.timeFrom(),
                        interval.timeUntil()
                ))
                .toList();

        return new ScheduleGroupDto(group.daysOfWeek(), intervals);
    }

    private static String normalizeQuery(String query) {
        return StringUtils.hasText(query) ? query.strip() : null;
    }

    private MapMarkersResponseDto loadMapMarkers(SearchFilters filters, MapBounds bounds, int zoom, int markerLimit) {
        MapMarkers markers = searchRepository.findMapMarkers(
                filters, bounds, zoom, markerLimit
        );

        List<MapPlaceResponseDto> places = markers.places().stream()
                .map(place -> new MapPlaceResponseDto(
                        place.placeId(),
                        place.name(),
                        place.location().latitude(),
                        place.location().longitude()
                ))
                .toList();

        List<MapClusterResponseDto> clusters = markers.clusters().stream()
                .map(cluster -> new MapClusterResponseDto(
                        cluster.location().latitude(),
                        cluster.location().longitude(),
                        cluster.count()
                ))
                .toList();

        return new MapMarkersResponseDto(places, clusters);
    }
}
