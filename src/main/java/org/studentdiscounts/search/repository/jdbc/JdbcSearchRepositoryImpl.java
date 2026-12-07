package org.studentdiscounts.search.repository.jdbc;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.studentdiscounts.search.model.*;
import org.studentdiscounts.search.repository.SearchRepository;
import org.studentdiscounts.search.repository.jdbc.sql.SearchSql;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;

@Repository
@RequiredArgsConstructor
public class JdbcSearchRepositoryImpl implements SearchRepository {

    private static final double WEB_MERCATOR_RADIUS_METERS = 6_378_137.0;

    private static final double WEB_MERCATOR_WORLD_WIDTH_METERS = 2 * Math.PI * WEB_MERCATOR_RADIUS_METERS;

    private static final int MAP_WORLD_SIZE_AT_ZOOM_ZERO = 512;
    private static final int CLUSTER_DISTANCE_PIXELS = 60;

    private static final TypeReference<List<ScheduleGroup>> SCHEDULE_TYPE = new TypeReference<>() {};

    private final JdbcClient jdbcClient;
    private final JsonMapper jsonMapper;

    @Override
    public List<SearchPlaceWithOffers> findPlacesWithOffers(SearchFilters filters, int limit, long offset) {
        List<SearchPlaceWithOffers> places = new ArrayList<>();
        Map<UUID, List<SearchOffer>> offersByPlace = new HashMap<>();

        var radius = filters.radius();

        String sql = radius == null ? SearchSql.FIND_PLACES_WITH_OFFERS : SearchSql.FIND_PLACES_WITH_OFFERS_BY_RADIUS;

        var statement = jdbcClient.sql(sql)
                .param("q", filters.q())
                .param("city", filters.city())
                .param("categoryCode", filters.categoryCode())
                .param("discountType", filters.discountType())
                .param("limit", limit)
                .param("offset", offset);

        if (radius != null){
            statement = statement
                    .param("lat", radius.center().latitude())
                    .param("lon", radius.center().longitude())
                    .param("radiusMeters", radius.radiusMeters());
        }

        statement.query(rs -> {
                    UUID placeId = rs.getObject("place_id", UUID.class);
                    List<SearchOffer> offers = offersByPlace.get(placeId);

                    if (offers == null) {
                        offers = new ArrayList<>();
                        offersByPlace.put(placeId, offers);

                        places.add(new SearchPlaceWithOffers(
                                mapPlace(rs, placeId),
                                Collections.unmodifiableList(offers)
                        ));
                    }

                    offers.add(mapOffer(rs, placeId));
                });

        return places;
    }

    @Override
    public boolean tryAdvanceRevision(SearchSyncState syncState) {
        return jdbcClient.sql(SearchSql.ADVANCE_REVISION)
                .param("entityType", syncState.entityType().name())
                .param("entityId", syncState.entityId())
                .param("revision", syncState.revision())
                .param("deleted", syncState.deleted())
                .update() == 1;
    }

    @Override
    public void upsertPlace(SearchPlace place) {
        jdbcClient.sql(SearchSql.UPSERT_PLACE)
                .param("placeId", place.placeId())
                .param("placeName", place.name())
                .param("city", place.city())
                .param("addressLine", place.addressLine())
                .param("longitude", place.location().longitude())
                .param("latitude", place.location().latitude())
                .param("categoryCode", place.categoryCode())
                .param("categoryName", place.categoryName())
                .param("timezone", place.timezone())
                .update();

    }

    @Override
    public void upsertOffer(SearchOffer offer) {
        jdbcClient.sql(SearchSql.UPSERT_OFFER)
                .param("offerId", offer.offerId())
                .param("placeId", offer.placeId())
                .param("discountType", offer.discountType().name())
                .param("discountValue", offer.discountValue())
                .param("lastVerifiedAt", offer.lastVerifiedAt())
                .param("validFrom", offer.validFrom())
                .param("validUntil", offer.validUntil())
                .param("schedule", jsonMapper.writeValueAsString(offer.schedule()))
                .update();
    }

    @Override
    public void deleteOffer(UUID offerId) {
        jdbcClient.sql(SearchSql.DELETE_OFFER)
                .param("offerId", offerId)
                .update();
    }

    @Override
    public MapMarkers findMapMarkers(SearchFilters filters, MapBounds bounds, int zoom, int markerLimit) {

        double worldSizePixels = Math.scalb((double) MAP_WORLD_SIZE_AT_ZOOM_ZERO, zoom);
        double metersPerPixel = WEB_MERCATOR_WORLD_WIDTH_METERS / worldSizePixels;
        double clusterDistance = CLUSTER_DISTANCE_PIXELS * metersPerPixel;

        return jdbcClient.sql(SearchSql.FIND_MAP_MARKERS)
                .param("q", filters.q())
                .param("city", filters.city())
                .param("categoryCode", filters.categoryCode())
                .param("discountType", filters.discountType())
                .param("west", bounds.west())
                .param("south", bounds.south())
                .param("east", bounds.east())
                .param("north", bounds.north())
                .param("zoom", zoom)
                .param("markerLimit", markerLimit)
                .param("clusterDistance", clusterDistance)
                .query(rs -> {
                    List<MapPlace> places = new ArrayList<>();
                    List<MapCluster> clusters = new ArrayList<>();

                    while (rs.next()) {
                        long count = rs.getLong("count");
                        var location = new Location(
                                rs.getDouble("latitude"),
                                rs.getDouble("longitude")
                        );

                        if (count == 1) {
                            places.add(new MapPlace(
                                    rs.getObject("place_id", UUID.class),
                                    rs.getString("name"),
                                    location
                            ));
                        } else {
                            clusters.add(new MapCluster(location, count));
                        }
                    }

                    return new MapMarkers(places, clusters);
                });
    }


    private static SearchPlace mapPlace(ResultSet rs, UUID placeId) throws SQLException {
        return new SearchPlace(
                placeId,
                rs.getString("name"),
                rs.getString("city"),
                rs.getString("address_line"),
                new Location(rs.getDouble("latitude"), rs.getDouble("longitude")),
                rs.getString("category_code"),
                rs.getString("category_name"),
                rs.getString("timezone")
        );
    }

    private SearchOffer mapOffer(ResultSet rs, UUID placeId) throws SQLException {
        return new SearchOffer(
                rs.getObject("offer_id", UUID.class),
                placeId,
                DiscountType.valueOf(rs.getString("discount_type")),
                rs.getBigDecimal("discount_value"),
                rs.getObject("last_verified_at", OffsetDateTime.class),
                rs.getObject("valid_from", LocalDate.class),
                rs.getObject("valid_until", LocalDate.class),
                jsonMapper.readValue(
                        rs.getString("schedule_preview"),
                        SCHEDULE_TYPE
                )
        );
    }
}
