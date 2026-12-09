CREATE INDEX search_places_map_location_gist
    ON search_places USING gist ((location::geometry));