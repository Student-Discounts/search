package org.studentdiscounts.search.integration;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.studentdiscounts.search.dto.request.SearchFiltersRequestDto;
import org.studentdiscounts.search.dto.response.OfferResponseDto;
import org.studentdiscounts.search.dto.response.PlaceWithOffersResponseDto;
import org.studentdiscounts.search.dto.response.ScheduleGroupDto;
import org.studentdiscounts.search.service.SearchService;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.kafka.listener.auto-startup=false"
)
@DirtiesContext
@Sql(statements = {
        "TRUNCATE search_offers, search_places",
        """
        INSERT INTO search_places (place_id, place_name, city, address_line, location,
                                   category_code, category_name, timezone)
        SELECT id::uuid, name, city, 'Тестовый адрес',
               ST_SetSRID(ST_MakePoint(longitude, latitude), 4326)::geography,
               category, category_name, 'Europe/Moscow'
        FROM (VALUES
            ('00000000-0000-0000-0000-000000000001', 'Кофейня «Маяк»', 'Казань', 'coffee', 'Кофейни', 49.12, 55.79),
            ('00000000-0000-0000-0000-000000000002', 'Кофейня «Маяк»', 'Самара', 'coffee', 'Кофейни', 50.10, 53.195),
            ('00000000-0000-0000-0000-000000000003', 'Пекарня «Маяк»', 'Казань', 'bakery', 'Пекарни', 49.13, 55.80),
            ('00000000-0000-0000-0000-000000000004', 'Кофейня «Орбита»', 'Казань', 'coffee', 'Кофейни', 49.14, 55.81)
        ) AS places(id, name, city, category, category_name, longitude, latitude);
        """,
        """
        INSERT INTO search_offers (offer_id, place_id, discount_type, discount_value,
                                   last_verified_at, valid_from, valid_until, schedule_preview)
        SELECT id::uuid, place::uuid, type::discount_type, discount, verified::timestamptz,
               starts_on, ends_on, schedule::jsonb
        FROM (VALUES
            ('10000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000001',
             'PERCENT', 15, '2026-11-25T10:00:00Z', NULL, NULL,
             '[{"daysOfWeek":[1,3],"intervals":[{"timeFrom":"09:00","timeUntil":"18:00"}]}]'),
            ('10000000-0000-0000-0000-000000000002', '00000000-0000-0000-0000-000000000001',
             'FIXED_AMOUNT', 100, '2026-11-25T11:00:00Z', NULL, NULL, '[]'),
            ('10000000-0000-0000-0000-000000000003', '00000000-0000-0000-0000-000000000002',
             'PERCENT', 20, '2026-11-25T10:00:00Z', NULL, NULL, '[]'),
            ('10000000-0000-0000-0000-000000000004', '00000000-0000-0000-0000-000000000003',
             'PERCENT', 25, '2026-11-25T10:00:00Z', NULL, NULL, '[]'),
            ('10000000-0000-0000-0000-000000000005', '00000000-0000-0000-0000-000000000001',
             'PERCENT', 30, '2026-11-25T12:00:00Z', NULL, CURRENT_DATE - 2, '[]'),
            ('10000000-0000-0000-0000-000000000006', '00000000-0000-0000-0000-000000000004',
             'PERCENT', 35, '2026-11-25T10:00:00Z', CURRENT_DATE + 2, NULL, '[]')
        ) AS offers(id, place, type, discount, verified, starts_on, ends_on, schedule);
        """
})
class SearchServiceIntegrationTest {

    private static final UUID KAZAN_COFFEE_SHOP = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID SAMARA_COFFEE_SHOP = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID KAZAN_BAKERY = UUID.fromString("00000000-0000-0000-0000-000000000003");
    private static final UUID PERCENT_OFFER = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID FIXED_AMOUNT_OFFER = UUID.fromString("10000000-0000-0000-0000-000000000002");

    @Container
    static final PostgreSQLContainer postgres = new PostgreSQLContainer(
            DockerImageName.parse("postgis/postgis:17-3.5").asCompatibleSubstituteFor("postgres")
    ).withCreateContainerCmdModifier(cmd -> cmd.withPlatform("linux/amd64"));

    @DynamicPropertySource
    static void configureDatasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    private SearchService searchService;

    @Test
    void filtersPlacesByTextCityAndCategoryAndOffersByDiscountType() {
        var filters = new SearchFiltersRequestDto("мая", "Казань", "coffee", "PERCENT", null, null, null);

        assertThat(searchService.getPlacesWithOffers(filters, 10, 0))
                .singleElement()
                .satisfies(place -> {
                    assertThat(place.placeId()).isEqualTo(KAZAN_COFFEE_SHOP);
                    assertThat(place.offers()).singleElement().satisfies(offer -> {
                        assertThat(offer.offerId()).isEqualTo(PERCENT_OFFER);
                        assertThat(offer.discountValue()).isEqualByComparingTo("15");
                        assertThat(offer.schedule()).containsExactly(new ScheduleGroupDto(
                                List.of(1, 3), List.of(new ScheduleGroupDto.IntervalDto("09:00", "18:00"))
                        ));
                    });
                });
    }

    @Test
    void returnsEmptyResultsForUnrelatedQuery() {
        var filters = new SearchFiltersRequestDto("театр", "Казань", "coffee", "PERCENT", null, null, null);

        assertThat(searchService.getPlacesWithOffers(filters, 10, 0)).isEmpty();
    }

    @Test
    void paginatesPlacesAndReturnsOnlyCurrentlyValidOffersInVerificationOrder() {
        var filters = new SearchFiltersRequestDto(null, null, null, null, null, null, null);

        assertThat(searchService.getPlacesWithOffers(filters, 1, 0))
                .singleElement()
                .satisfies(place -> {
                    assertThat(place.placeId()).isEqualTo(KAZAN_COFFEE_SHOP);
                    assertThat(place.offers()).extracting(OfferResponseDto::offerId)
                            .containsExactly(FIXED_AMOUNT_OFFER, PERCENT_OFFER);
                });
        assertThat(searchService.getPlacesWithOffers(filters, 2, 1))
                .extracting(PlaceWithOffersResponseDto::placeId)
                .containsExactly(SAMARA_COFFEE_SHOP, KAZAN_BAKERY);
        assertThat(searchService.getPlacesWithOffers(filters, 1, 3)).isEmpty();
    }

    @Test
    void filtersPlacesByRadiusBeforePagination() {
        var withoutRadius = new SearchFiltersRequestDto("мая", null, "coffee", "PERCENT", null, null, null);
        var nearSamara = new SearchFiltersRequestDto("мая", null, "coffee", "PERCENT", 53.20, 50.10, 2_000);

        assertThat(searchService.getPlacesWithOffers(withoutRadius, 1, 0))
                .extracting(PlaceWithOffersResponseDto::placeId)
                .containsExactly(KAZAN_COFFEE_SHOP);
        assertThat(searchService.getPlacesWithOffers(nearSamara, 1, 0))
                .extracting(PlaceWithOffersResponseDto::placeId)
                .containsExactly(SAMARA_COFFEE_SHOP);
        assertThat(searchService.getPlacesWithOffers(nearSamara, 1, 1)).isEmpty();
    }
}
