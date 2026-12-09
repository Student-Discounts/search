package org.studentdiscounts.search.model;

import java.util.List;

public record MapMarkers(
        List<MapPlace> places,
        List<MapCluster> clusters
) {
}
