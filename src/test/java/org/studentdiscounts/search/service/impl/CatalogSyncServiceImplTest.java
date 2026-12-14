package org.studentdiscounts.search.service.impl;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.MockMakers;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.studentdiscounts.search.kafka.event.CatalogChangedEvent;
import org.studentdiscounts.search.kafka.event.payload.CatalogChangedPayload;
import org.studentdiscounts.search.kafka.event.payload.OfferSnapshot;
import org.studentdiscounts.search.kafka.event.payload.OfferSnapshot.OfferStatus;
import org.studentdiscounts.search.kafka.event.payload.PlaceSnapshot;
import org.studentdiscounts.search.model.DiscountType;
import org.studentdiscounts.search.model.Location;
import org.studentdiscounts.search.model.ScheduleGroup;
import org.studentdiscounts.search.model.SearchOffer;
import org.studentdiscounts.search.model.SearchPlace;
import org.studentdiscounts.search.model.SearchSyncState;
import org.studentdiscounts.search.repository.SearchRepository;
import org.studentdiscounts.search.service.event.SearchIndexUpdated;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.studentdiscounts.search.model.SearchSyncState.EntityType.OFFER;
import static org.studentdiscounts.search.model.SearchSyncState.EntityType.PLACE;

@ExtendWith(MockitoExtension.class)
class CatalogSyncServiceImplTest {

    private static final UUID PLACE_ID = UUID.fromString("a22049c0-127a-457a-b3b6-10b3e7ee0656");
    private static final UUID OFFER_ID = UUID.fromString("55ee4132-cafd-4175-aff6-5132a49a1964");
    private static final UUID EVENT_ID = UUID.fromString("01a21327-8db4-79f7-b2a1-7dcaa407565d");
    private static final Instant OCCURRED_AT = Instant.parse("2026-11-25T14:41:29Z");
    private static final OffsetDateTime VERIFIED_AT = OffsetDateTime.parse("2026-11-25T14:41:27Z");
    private static final LocalDate VALID_FROM = LocalDate.of(2026, 11, 1);
    private static final LocalDate VALID_UNTIL = LocalDate.of(2026, 11, 30);
    private static final BigDecimal DISCOUNT = new BigDecimal("15.00");
    private static final Location LOCATION = new Location(55.79, 49.12);
    private static final List<ScheduleGroup> SCHEDULE = List.of(
            new ScheduleGroup(List.of(1, 3, 5), List.of(new ScheduleGroup.Interval("09:00", "18:00")))
    );

    @Mock(mockMaker = MockMakers.PROXY)
    private SearchRepository searchRepository;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    private CatalogSyncServiceImpl catalogSyncService;

    @BeforeEach
    void setUp() {
        catalogSyncService = new CatalogSyncServiceImpl(searchRepository, eventPublisher);
    }

    @Test
    void appliesPlaceBeforeItsActiveOffer() {
        var placeRevision = new SearchSyncState(PLACE, PLACE_ID, 0, false);
        var offerRevision = new SearchSyncState(OFFER, OFFER_ID, 2, false);
        when(searchRepository.tryAdvanceRevision(placeRevision)).thenReturn(true);
        when(searchRepository.tryAdvanceRevision(offerRevision)).thenReturn(true);

        catalogSyncService.apply(event(Optional.of(placeSnapshot(0)), offerSnapshot(OfferStatus.ACTIVE, 2)));

        var writes = inOrder(searchRepository, eventPublisher);
        writes.verify(searchRepository).tryAdvanceRevision(placeRevision);
        writes.verify(searchRepository).upsertPlace(new SearchPlace(
                PLACE_ID, "Кофейня «Маяк»", "Казань", "ул. Баумана, 1",
                LOCATION, "coffee", "Кофейни", "Europe/Moscow"
        ));
        writes.verify(searchRepository).tryAdvanceRevision(offerRevision);
        writes.verify(searchRepository).upsertOffer(expectedOffer());
        writes.verify(eventPublisher).publishEvent(new SearchIndexUpdated());
        verifyNoMoreInteractions(searchRepository, eventPublisher);
    }

    @Test
    void appliesNewOfferRevisionEvenWhenPlaceRevisionIsRejected() {
        var placeRevision = new SearchSyncState(PLACE, PLACE_ID, 1, false);
        var offerRevision = new SearchSyncState(OFFER, OFFER_ID, 2, false);
        when(searchRepository.tryAdvanceRevision(placeRevision)).thenReturn(false);
        when(searchRepository.tryAdvanceRevision(offerRevision)).thenReturn(true);

        catalogSyncService.apply(event(Optional.of(placeSnapshot(1)), offerSnapshot(OfferStatus.ACTIVE, 2)));

        verify(searchRepository).tryAdvanceRevision(placeRevision);
        verify(searchRepository).tryAdvanceRevision(offerRevision);
        verify(searchRepository).upsertOffer(expectedOffer());
        verify(eventPublisher).publishEvent(new SearchIndexUpdated());
        verifyNoMoreInteractions(searchRepository, eventPublisher);
    }

    @ParameterizedTest
    @EnumSource(value = OfferStatus.class, names = "ACTIVE", mode = EnumSource.Mode.EXCLUDE)
    void deletesInactiveOfferWhenItsRevisionIsAccepted(OfferStatus status) {
        var revision = new SearchSyncState(OFFER, OFFER_ID, 3, true);
        when(searchRepository.tryAdvanceRevision(revision)).thenReturn(true);

        catalogSyncService.apply(event(Optional.empty(), offerSnapshot(status, 3)));

        var writes = inOrder(searchRepository);
        writes.verify(searchRepository).tryAdvanceRevision(revision);
        writes.verify(searchRepository).deleteOffer(OFFER_ID);
        verify(eventPublisher).publishEvent(new SearchIndexUpdated());
        verifyNoMoreInteractions(searchRepository, eventPublisher);
    }

    @ParameterizedTest
    @EnumSource(value = OfferStatus.class, names = {"ACTIVE", "ARCHIVED"})
    void skipsOfferWhenItsRevisionIsRejected(OfferStatus status) {
        var revision = new SearchSyncState(OFFER, OFFER_ID, 2, status == OfferStatus.ARCHIVED);
        when(searchRepository.tryAdvanceRevision(revision)).thenReturn(false);

        catalogSyncService.apply(event(Optional.empty(), offerSnapshot(status, 2)));

        verify(searchRepository).tryAdvanceRevision(revision);
        verifyNoMoreInteractions(searchRepository);
        verifyNoInteractions(eventPublisher);
    }

    private static CatalogChangedEvent event(Optional<PlaceSnapshot> place, OfferSnapshot... offers) {
        return new CatalogChangedEvent(
                EVENT_ID, "CatalogChanged", OCCURRED_AT, PLACE_ID,
                new CatalogChangedPayload(place, List.of(offers))
        );
    }

    private static PlaceSnapshot placeSnapshot(int revision) {
        return new PlaceSnapshot(
                revision, "Кофейня «Маяк»", "Казань", "ул. Баумана, 1",
                LOCATION, "coffee", "Кофейни", "Europe/Moscow"
        );
    }

    private static OfferSnapshot offerSnapshot(OfferStatus status, int revision) {
        return new OfferSnapshot(
                OFFER_ID, revision, status, DiscountType.PERCENT, DISCOUNT,
                VERIFIED_AT, VALID_FROM, VALID_UNTIL, SCHEDULE
        );
    }

    private static SearchOffer expectedOffer() {
        return new SearchOffer(
                OFFER_ID, PLACE_ID, DiscountType.PERCENT, DISCOUNT,
                VERIFIED_AT, VALID_FROM, VALID_UNTIL, SCHEDULE
        );
    }
}
