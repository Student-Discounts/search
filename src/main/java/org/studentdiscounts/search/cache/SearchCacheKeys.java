package org.studentdiscounts.search.cache;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.studentdiscounts.search.model.MapBounds;
import org.studentdiscounts.search.model.SearchFilters;
import tools.jackson.databind.json.JsonMapper;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

@Component
@RequiredArgsConstructor
public class SearchCacheKeys {

    private static final String PREFIX = "search:v1:";
    static final String GENERATION_KEY = PREFIX + "generation";

    private final JsonMapper jsonMapper;

    public String places(String generation, SearchFilters filters, int limit, int offset) {
        return key("places", generation, List.of(filters, limit, offset));
    }

    public String map(String generation, SearchFilters filters, MapBounds bounds, int zoom, int markerLimit) {
        return key("map", generation, List.of(filters, bounds, zoom, markerLimit));
    }

    private String key(String view, String generation, List<?> parameters) {
        byte[] bytes = jsonMapper.writeValueAsBytes(parameters);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            return PREFIX + view + ":" + generation + ":" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }
}
