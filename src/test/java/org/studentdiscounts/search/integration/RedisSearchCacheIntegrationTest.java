package org.studentdiscounts.search.integration;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;
import org.studentdiscounts.search.cache.SearchCacheKeys;
import org.studentdiscounts.search.dto.request.MapSearchRequestDto;
import org.studentdiscounts.search.dto.request.SearchFiltersRequestDto;
import org.studentdiscounts.search.dto.response.MapMarkersResponseDto;
import org.studentdiscounts.search.dto.response.PlaceWithOffersResponseDto;
import org.studentdiscounts.search.kafka.event.CatalogChangedEvent;
import org.studentdiscounts.search.kafka.event.payload.CatalogChangedPayload;
import org.studentdiscounts.search.kafka.event.payload.OfferSnapshot;
import org.studentdiscounts.search.kafka.event.payload.PlaceSnapshot;
import org.studentdiscounts.search.model.Location;
import org.studentdiscounts.search.model.MapBounds;
import org.studentdiscounts.search.model.ScheduleGroup;
import org.studentdiscounts.search.model.SearchFilters;
import org.studentdiscounts.search.repository.SearchRepository;
import org.studentdiscounts.search.service.CatalogSyncService;
import org.studentdiscounts.search.service.SearchService;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.studentdiscounts.search.kafka.event.payload.OfferSnapshot.OfferStatus.ACTIVE;
import static org.studentdiscounts.search.model.DiscountType.PERCENT;

@Testcontainers
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "spring.kafka.listener.auto-startup=false",
                "spring.data.redis.connect-timeout=2s",
                "spring.data.redis.timeout=2s",
                "search.cache.enabled=true",
                "search.cache.ttl=3m"
        }
)
@DirtiesContext
class RedisSearchCacheIntegrationTest {

    private static final String GENERATION_KEY = "search:v1:generation";
    private static final String ORIGINAL_NAME = "Кофейня «Маяк»";
    private static final String UPDATED_NAME = "Кофейня «Орбита»";
    private static final OffsetDateTime VERIFIED_AT = OffsetDateTime.parse("2026-11-25T12:00:00Z");
    private static final MapBounds BOUNDS = new MapBounds(49.0, 55.7, 49.3, 55.9);
    private static final int ZOOM = 15;
    private static final int LIMIT = 20;

    @Container
    static final PostgreSQLContainer postgres = new PostgreSQLContainer(
            DockerImageName.parse("postgis/postgis:17-3.5").asCompatibleSubstituteFor("postgres")
    ).withCreateContainerCmdModifier(cmd -> cmd.withPlatform("linux/amd64"));

    @Container
    static final GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:8.6.10-alpine"))
            .withExposedPorts(6379);

    @DynamicPropertySource
    static void configureContainers(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", redis::getFirstMappedPort);
    }

    @Autowired
    private CatalogSyncService catalogSyncService;

    @Autowired
    private SearchService searchService;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private SearchCacheKeys cacheKeys;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @MockitoSpyBean
    private SearchRepository searchRepository;

    @Test
    void readsFeedAndMapFromRedisOnRepeatedRequests() {
        var fixture = seedCatalog();
        var firstFeed = feed(fixture);
        var firstMap = map(fixture);
        assertThat(firstFeed).singleElement().satisfies(place -> {
            assertThat(place.placeId()).isEqualTo(fixture.placeId());
            assertThat(place.offers()).singleElement()
                    .satisfies(offer -> assertThat(offer.offerId()).isEqualTo(fixture.offerId()));
        });
        assertThat(firstMap.places()).singleElement()
                .satisfies(place -> assertThat(place.placeId()).isEqualTo(fixture.placeId()));

        assertThat(feed(fixture)).isEqualTo(firstFeed);
        assertThat(map(fixture)).isEqualTo(firstMap);

        var filters = new SearchFilters(null, fixture.city(), null, null, null);
        verify(searchRepository).findPlacesWithOffers(filters, LIMIT, 0L);
        verify(searchRepository).findMapMarkers(filters, BOUNDS, ZOOM, LIMIT);

        String generation = generation();
        assertThat(generation).isNotBlank();
        assertThat(redisTemplate.getExpire(cacheKeys.places(generation, filters, LIMIT, 0)))
                .isBetween(1L, 180L);
        assertThat(redisTemplate.getExpire(cacheKeys.map(generation, filters, BOUNDS, ZOOM, LIMIT)))
                .isBetween(1L, 180L);
    }

    @Test
    void invalidatesFeedAndMapAfterCommitButIgnoresReplayedRevision() {
        var fixture = seedCatalog();
        assertResults(fixture, ORIGINAL_NAME, "10.00");
        String oldGeneration = generation();
        var update = event(fixture, 1, UPDATED_NAME, "15.00");

        transactionTemplate.executeWithoutResult(status -> {
            catalogSyncService.apply(update);
            assertThat(generation()).isEqualTo(oldGeneration);
        });

        String newGeneration = generation();
        assertThat(newGeneration).isNotBlank().isNotEqualTo(oldGeneration);
        assertResults(fixture, UPDATED_NAME, "15.00");

        catalogSyncService.apply(update);
        assertThat(generation()).isEqualTo(newGeneration);
    }

    @Test
    void keepsCacheGenerationWhenCatalogUpdateRollsBack() {
        var fixture = seedCatalog();
        assertResults(fixture, ORIGINAL_NAME, "10.00");
        String generationBeforeRollback = generation();

        transactionTemplate.executeWithoutResult(status -> {
            catalogSyncService.apply(event(fixture, 1, UPDATED_NAME, "15.00"));
            status.setRollbackOnly();
        });

        assertThat(generation()).isEqualTo(generationBeforeRollback);
        assertResults(fixture, ORIGINAL_NAME, "10.00");
    }

    private String generation() {
        return redisTemplate.opsForValue().get(GENERATION_KEY);
    }

    private List<PlaceWithOffersResponseDto> feed(CatalogFixture fixture) {
        var request = new SearchFiltersRequestDto(null, fixture.city(), null, null, null, null, null);
        return searchService.getPlacesWithOffers(request, LIMIT, 0);
    }

    private MapMarkersResponseDto map(CatalogFixture fixture) {
        var request = new MapSearchRequestDto(BOUNDS.west(), BOUNDS.east(), BOUNDS.south(), BOUNDS.north(),
                ZOOM, LIMIT, null, fixture.city(), null, null);
        return searchService.getMapMarkers(request);
    }

    private void assertResults(CatalogFixture fixture, String name, String discount) {
        assertThat(feed(fixture)).singleElement().satisfies(place -> {
            assertThat(place.name()).isEqualTo(name);
            assertThat(place.offers()).singleElement()
                    .satisfies(offer -> assertThat(offer.discountValue()).isEqualByComparingTo(discount));
        });
        assertThat(map(fixture).places()).singleElement()
                .satisfies(place -> assertThat(place.name()).isEqualTo(name));
    }

    private CatalogFixture seedCatalog() {
        UUID placeId = UUID.randomUUID();
        var fixture = new CatalogFixture(placeId, UUID.randomUUID(), "Казань " + placeId);
        catalogSyncService.apply(event(fixture, 0, ORIGINAL_NAME, "10.00"));
        return fixture;
    }

    private static CatalogChangedEvent event(CatalogFixture fixture, int revision, String name, String discount) {
        var place = new PlaceSnapshot(revision, name, fixture.city(), "Тестовый адрес",
                new Location(55.79, 49.12), "coffee", "Кофейни", "Europe/Moscow");
        var schedule = new ScheduleGroup(List.of(1, 3), List.of(new ScheduleGroup.Interval("09:00", "18:00")));
        var offer = new OfferSnapshot(fixture.offerId(), revision, ACTIVE, PERCENT, new BigDecimal(discount),
                VERIFIED_AT, LocalDate.of(2000, 1, 1), null, List.of(schedule));
        return new CatalogChangedEvent(UUID.randomUUID(), "CatalogChanged", VERIFIED_AT.toInstant(),
                fixture.placeId(), new CatalogChangedPayload(Optional.of(place), List.of(offer)));
    }

    private record CatalogFixture(UUID placeId, UUID offerId, String city) {
    }
}
