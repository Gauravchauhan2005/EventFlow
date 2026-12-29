package com.eventflow.inventory.controller;

import com.eventflow.inventory.domain.InventoryItem;
import com.eventflow.inventory.domain.InventoryReservation;
import com.eventflow.inventory.repository.DynamoDbInventoryRepository;
import com.eventflow.inventory.service.InventoryService;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/inventory")
public class InventoryController {

    private final DynamoDbInventoryRepository repository;
    private final InventoryService inventoryService;

    public InventoryController(DynamoDbInventoryRepository repository, InventoryService inventoryService) {
        this.repository = repository;
        this.inventoryService = inventoryService;
    }

    @GetMapping
    public List<InventoryItem> listAll() {
        return repository.findAll();
    }

    @GetMapping("/{sku}")
    public ResponseEntity<InventoryItem> getBySku(@PathVariable String sku) {
        return repository.findBySku(sku)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/{sku}/restock")
    public ResponseEntity<InventoryItem> restock(
            @PathVariable String sku,
            @RequestBody Map<String, Integer> body
    ) {
        int qty = body.getOrDefault("quantity", 0);
        if (qty <= 0 || qty > 10_000) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.ok(repository.restock(sku, qty));
    }

    @GetMapping("/reservations/{orderId}")
    public ResponseEntity<InventoryReservation> getReservation(@PathVariable String orderId) {
        return repository.findReservation(orderId)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/admin/simulation")
    public Map<String, Boolean> getSimulation() {
        return Map.of("forceTransientFailure", inventoryService.isForceTransientFailure());
    }

    @PostMapping("/admin/simulation")
    public Map<String, Boolean> updateSimulation(@RequestBody Map<String, Boolean> body) {
        boolean enabled = Boolean.TRUE.equals(body.get("forceTransientFailure"));
        inventoryService.setForceTransientFailure(enabled);
        return Map.of("forceTransientFailure", enabled);
    }
}
