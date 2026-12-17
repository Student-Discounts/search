package org.studentdiscounts.search.cache;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.studentdiscounts.search.dto.response.MapMarkersResponseDto;
import org.studentdiscounts.search.dto.response.PlaceWithOffersResponseDto;
import org.studentdiscounts.search.model.MapBounds;
import org.studentdiscounts.search.model.SearchFilters;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

@Slf4j
@Component
public class RedisSearchCache {

    private static final TypeReference<List<PlaceWithOffersResponseDto>> PLACES_TYPE = new TypeReference<>() {};
    private static final TypeReference<MapMarkersResponseDto> MAP_TYPE = new TypeReference<>() {};

    private final StringRedisTemplate redis;
    private final SearchCacheKeys keys;
    private final JsonMapper jsonMapper;
    private final boolean enabled;
    private final Duration ttl;

    public RedisSearchCache(StringRedisTemplate redis,
                            SearchCacheKeys keys,
                            JsonMapper jsonMapper,
                            @Value("${search.cache.enabled}") boolean enabled,
                            @Value("${search.cache.ttl}") Duration ttl
    ) {
        this.redis = redis;
        this.keys = keys;
        this.jsonMapper = jsonMapper;
        this.enabled = enabled;
        this.ttl = ttl;
    }

    public List<PlaceWithOffersResponseDto> getPlaces(
            SearchFilters filters, int limit, int offset,
            Supplier<List<PlaceWithOffersResponseDto>> load
    ) {
        return getOrLoad(generation -> keys.places(generation, filters, limit, offset), PLACES_TYPE, load);
    }

    public MapMarkersResponseDto getMapMarkers(
            SearchFilters filters, MapBounds bounds, int zoom, int markerLimit,
            Supplier<MapMarkersResponseDto> load
    ) {
        return getOrLoad(
                generation -> keys.map(generation, filters, bounds, zoom, markerLimit),
                MAP_TYPE,
                load
        );
    }

    private <T> T getOrLoad(Function<String, String> keyForGeneration, TypeReference<T> type, Supplier<T> load) {
        if (!enabled) {
            return load.get();
        }

        String key = null;
        try {
            String generation = getOrCreateGeneration();
            if (generation != null) {
                key = keyForGeneration.apply(generation);
                String json = redis.opsForValue().get(key);
                if (json != null) {
                    T cached = jsonMapper.readValue(json, type);
                    if (cached != null) {
                        return cached;
                    }
                }
            }
        } catch (DataAccessException ex) {
            key = null;
            log.debug("Search cache read failed", ex);
        } catch (JacksonException ex) {
            log.debug("Search cache JSON could not be processed");
        }

        T result = load.get();

        if (key != null) {
            try {
                redis.opsForValue().set(key, jsonMapper.writeValueAsString(result), ttl);
            } catch (DataAccessException | JacksonException ex) {
                log.debug("Search cache write failed");
            }
        }
        return result;
    }

    public void invalidateAll() {
        if (!enabled) {
            return;
        }

        try {
            redis.opsForValue().set(SearchCacheKeys.GENERATION_KEY, UUID.randomUUID().toString());
        } catch (DataAccessException ex) {
            log.warn("Could not invalidate search cache", ex);
        }
    }

    private String getOrCreateGeneration() {
        var values = redis.opsForValue();
        String current = values.get(SearchCacheKeys.GENERATION_KEY);
        if (current != null) {
            return current;
        }

        String candidate = UUID.randomUUID().toString();
        if (Boolean.TRUE.equals(values.setIfAbsent(SearchCacheKeys.GENERATION_KEY, candidate))) {
            return candidate;
        }
        return values.get(SearchCacheKeys.GENERATION_KEY);
    }
}
