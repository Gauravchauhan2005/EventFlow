package com.eventflow.order.repository;

import com.eventflow.order.domain.CatalogItem;
import java.util.Optional;

public interface InventoryCatalogReader {
    Optional<CatalogItem> findBySku(String sku);
}
