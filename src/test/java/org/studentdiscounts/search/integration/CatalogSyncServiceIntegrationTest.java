package org.studentdiscounts.search.integration;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.studentdiscounts.search.kafka.event.CatalogChangedEvent;
import org.studentdiscounts.search.kafka.event.payload.CatalogChangedPayload;
import org.studentdiscounts.search.kafka.event.payload.OfferSnapshot;
import org.studentdiscounts.search.kafka.event.payload.PlaceSnapshot;
import org.studentdiscounts.search.model.Location;
import org.studentdiscounts.search.service.CatalogSyncService;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.studentdiscounts.search.kafka.event.payload.OfferSnapshot.OfferStatus.ACTIVE;
import static org.studentdiscounts.search.kafka.event.payload.OfferSnapshot.OfferStatus.ARCHIVED;
import static org.studentdiscounts.search.model.DiscountType.PERCENT;

@Testcontainers
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.kafka.listener.auto-startup=false"
)
@DirtiesContext
class CatalogSyncServiceIntegrationTest {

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
    private CatalogSyncService catalogSyncService;

    @Autowired
    private JdbcClient jdbc;

    @Test
    void appliesOnlyNewerPlaceRevisions() {
        var placeId = UUID.randomUUID();

        catalogSyncService.apply(event(placeId, Optional.of(place(0, "Кофейня «Маяк»"))));
        assertThat(placeName(placeId)).contains("Кофейня «Маяк»");

        catalogSyncService.apply(event(placeId, Optional.of(place(1, "Кофейня «Орбита»"))));
        catalogSyncService.apply(event(placeId, Optional.of(place(1, "Повтор той же ревизии"))));
        catalogSyncService.apply(event(placeId, Optional.of(place(0, "Старое название"))));

        assertThat(placeName(placeId)).contains("Кофейня «Орбита»");
    }

    @Test
    void archivesOfferAndIgnoresAnOlderActiveRevision() {
        var placeId = UUID.randomUUID();
        var offerId = UUID.randomUUID();

        catalogSyncService.apply(event(
                placeId, Optional.of(place(0, "Кофейня «Маяк»")), offer(offerId, 0, ACTIVE, "10")
        ));
        assertThat(discountValues(offerId)).containsExactly(new BigDecimal("10.00"));

        var update = event(placeId, Optional.empty(), offer(offerId, 1, ACTIVE, "15"));
        catalogSyncService.apply(update);
        assertThat(discountValues(offerId)).containsExactly(new BigDecimal("15.00"));

        catalogSyncService.apply(event(placeId, Optional.empty(), offer(offerId, 2, ARCHIVED, "15")));
        assertThat(discountValues(offerId)).isEmpty();

        catalogSyncService.apply(update);

        assertThat(discountValues(offerId)).isEmpty();
        assertThat(jdbc.sql("""
                SELECT revision FROM search_sync_state
                WHERE entity_type = 'OFFER' AND entity_id = :id AND is_deleted
                """)
                .param("id", offerId)
                .query(Integer.class)
                .list()).containsExactly(2);
    }

    @Test
    void rollsBackPlaceAndRevisionsWhenOfferViolatesDatabaseConstraint() {
        var placeId = UUID.randomUUID();
        var offerId = UUID.randomUUID();
        var invalidEvent = event(
                placeId, Optional.of(place(0, "Кофейня «Маяк»")), offer(offerId, 0, ACTIVE, "101")
        );

        assertThatThrownBy(() -> catalogSyncService.apply(invalidEvent))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(placeName(placeId)).isEmpty();
        assertThat(discountValues(offerId)).isEmpty();
        assertThat(jdbc.sql("""
                SELECT entity_id FROM search_sync_state WHERE entity_id IN (:placeId, :offerId)
                """)
                .param("placeId", placeId)
                .param("offerId", offerId)
                .query(UUID.class)
                .list()).isEmpty();
    }

    private Optional<String> placeName(UUID placeId) {
        return jdbc.sql("SELECT place_name FROM search_places WHERE place_id = :id")
                .param("id", placeId)
                .query(String.class)
                .optional();
    }

    private List<BigDecimal> discountValues(UUID offerId) {
        return jdbc.sql("SELECT discount_value FROM search_offers WHERE offer_id = :id")
                .param("id", offerId)
                .query(BigDecimal.class)
                .list();
    }

    private static CatalogChangedEvent event(UUID placeId, Optional<PlaceSnapshot> place, OfferSnapshot... offers) {
        return new CatalogChangedEvent(
                UUID.randomUUID(), "CatalogChanged", Instant.parse("2026-11-25T12:00:00Z"),
                placeId, new CatalogChangedPayload(place, List.of(offers))
        );
    }

    private static PlaceSnapshot place(int revision, String name) {
        return new PlaceSnapshot(
                revision, name, "Казань", "Тестовый адрес", new Location(55.79, 49.12),
                "coffee", "Кофейни", "Europe/Moscow"
        );
    }

    private static OfferSnapshot offer(UUID id, int revision, OfferSnapshot.OfferStatus status, String value) {
        return new OfferSnapshot(
                id, revision, status, PERCENT, new BigDecimal(value),
                OffsetDateTime.parse("2026-11-25T12:00:00Z"), null, null, List.of()
        );
    }
}
