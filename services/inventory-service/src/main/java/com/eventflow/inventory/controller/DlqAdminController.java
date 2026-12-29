package com.eventflow.inventory.controller;

import com.eventflow.inventory.service.DlqAdminService;
import com.eventflow.inventory.service.DlqAdminService.DlqMessageDetail;
import com.eventflow.inventory.service.DlqAdminService.DlqQueueStatus;
import com.eventflow.inventory.service.DlqAdminService.ReplayResult;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/dlq")
public class DlqAdminController {

    private final DlqAdminService dlqAdminService;

    public DlqAdminController(DlqAdminService dlqAdminService) {
        this.dlqAdminService = dlqAdminService;
    }

    @GetMapping("/status")
    public List<DlqQueueStatus> status() {
        return dlqAdminService.getAllStatuses();
    }

    @GetMapping("/{queueKey}/messages")
    public ResponseEntity<?> peek(
            @PathVariable String queueKey,
            @RequestParam(defaultValue = "10") int limit
    ) {
        try {
            List<DlqMessageDetail> msgs = dlqAdminService.peekMessages(queueKey, limit);
            return ResponseEntity.ok(msgs);
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
        }
    }

    @PostMapping("/{queueKey}/replay")
    public ResponseEntity<?> replay(
            @PathVariable String queueKey,
            @RequestParam(defaultValue = "50") int maxMessages
    ) {
        try {
            ReplayResult result = dlqAdminService.replay(queueKey, maxMessages);
            return ResponseEntity.ok(result);
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
        }
    }
}
