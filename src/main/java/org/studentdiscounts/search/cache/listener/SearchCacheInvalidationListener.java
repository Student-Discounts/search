package org.studentdiscounts.search.cache.listener;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.studentdiscounts.search.cache.RedisSearchCache;
import org.studentdiscounts.search.service.event.SearchIndexUpdated;

@Component
@RequiredArgsConstructor
public class SearchCacheInvalidationListener {

    private final RedisSearchCache searchCache;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onSearchIndexUpdated(SearchIndexUpdated searchIndexUpdated){
        searchCache.invalidateAll();
    }
}
