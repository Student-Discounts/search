package org.studentdiscounts.search.service.impl;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.MockMakers;
import org.mockito.junit.jupiter.MockitoExtension;
import org.studentdiscounts.search.cache.RedisSearchCache;
import org.studentdiscounts.search.dto.request.SearchFiltersRequestDto;
import org.studentdiscounts.search.dto.response.OfferResponseDto;
import org.studentdiscounts.search.dto.response.PlaceWithOffersResponseDto;
import org.studentdiscounts.search.dto.response.ScheduleGroupDto;
import org.studentdiscounts.search.model.DiscountType;
import org.studentdiscounts.search.model.Location;
import org.studentdiscounts.search.model.ScheduleGroup;
import org.studentdiscounts.search.model.SearchFilters;
import org.studentdiscounts.search.model.SearchOffer;
import org.studentdiscounts.search.model.SearchPlace;
import org.studentdiscounts.search.model.SearchPlaceWithOffers;
import org.studentdiscounts.search.repository.SearchRepository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SearchServiceImplTest {

    @Mock(mockMaker = MockMakers.PROXY)
    private SearchRepository searchRepository;

    @Mock
    private RedisSearchCache searchCache;

    private SearchServiceImpl searchService;

    @BeforeEach
    void setUp() {
        searchService = new SearchServiceImpl(searchRepository, searchCache);
        when(searchCache.getPlaces(any(), anyInt(), anyInt(), any())).thenAnswer(invocation -> {
            Supplier<List<PlaceWithOffersResponseDto>> load = invocation.getArgument(3);
            return load.get();
        });
    }

    @Test
    void passesNormalizedQueryAndFiltersAndMapsPlacesWithOffers() {
        var placeId = UUID.fromString("74bad781-130d-4d21-aa3c-75121c831693");
        var offerId = UUID.fromString("14177af7-761e-46b4-abc2-863b94ae6e21");
        var verifiedAt = OffsetDateTime.parse("2026-11-25T12:00:00Z");
        var validFrom = LocalDate.of(2026, 11, 1);
        var validUntil = LocalDate.of(2026, 11, 30);
        var discount = new BigDecimal("15.00");
        var schedule = new ScheduleGroup(
                List.of(1, 3, 5),
                List.of(new ScheduleGroup.Interval("09:00", "12:00"),
                        new ScheduleGroup.Interval("13:00", "18:00"))
        );
        var place = new SearchPlace(
                placeId, "Кофейня «Маяк»", "Казань", "ул. Баумана, 1",
                new Location(55.79, 49.12), "coffee", "Кофейни", "Europe/Moscow"
        );
        var offer = new SearchOffer(
                offerId, placeId, DiscountType.PERCENT, discount, verifiedAt,
                validFrom, validUntil, List.of(schedule)
        );
        var request = new SearchFiltersRequestDto(
                "  маяк  ", "Казань", "coffee", "PERCENT", 55.80, 49.13, 2_000
        );
        var filters = new SearchFilters(
                "маяк", "Казань", "coffee", "PERCENT",
                new SearchFilters.RadiusFilter(new Location(55.80, 49.13), 2_000)
        );
        when(searchRepository.findPlacesWithOffers(filters, 10, 20L))
                .thenReturn(List.of(new SearchPlaceWithOffers(place, List.of(offer))));

        var result = searchService.getPlacesWithOffers(request, 10, 20);

        var expectedSchedule = new ScheduleGroupDto(
                List.of(1, 3, 5),
                List.of(new ScheduleGroupDto.IntervalDto("09:00", "12:00"),
                        new ScheduleGroupDto.IntervalDto("13:00", "18:00"))
        );
        var expectedOffer = new OfferResponseDto(
                offerId, "PERCENT", discount, verifiedAt, validFrom, validUntil, List.of(expectedSchedule)
        );
        assertThat(result).containsExactly(new PlaceWithOffersResponseDto(
                placeId, "Кофейня «Маяк»", "Казань", "ул. Баумана, 1",
                "coffee", "Кофейни", List.of(expectedOffer)
        ));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  ", "\t\n"})
    void treatsMissingOrBlankQueryAsAbsentAndReturnsEmptyResults(String query) {
        var request = new SearchFiltersRequestDto(query, "Казань", null, null, null, null, null);
        var filters = new SearchFilters(null, "Казань", null, null, null);
        when(searchRepository.findPlacesWithOffers(filters, 10, 0L))
                .thenReturn(List.of());

        assertThat(searchService.getPlacesWithOffers(request, 10, 0)).isEmpty();

        verify(searchRepository).findPlacesWithOffers(filters, 10, 0L);
    }
}
