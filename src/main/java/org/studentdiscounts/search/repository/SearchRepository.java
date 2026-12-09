package org.studentdiscounts.search.repository;

import org.studentdiscounts.search.model.*;

import java.util.List;
import java.util.UUID;

public interface SearchRepository {

    List<SearchPlaceWithOffers> findPlacesWithOffers(SearchFilters filters, int limit, long offset);

    boolean tryAdvanceRevision(SearchSyncState syncState);

    void upsertPlace(SearchPlace place);

    void upsertOffer(SearchOffer offer);

    void deleteOffer(UUID offerId);

    MapMarkers findMapMarkers(SearchFilters filters, MapBounds bounds, int zoom, int markerLimit);
}
