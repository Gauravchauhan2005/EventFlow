package com.eventflow.notification.controller;

import com.eventflow.notification.service.NotificationListener;
import com.eventflow.notification.service.NotificationListener.NotificationRecord;
import java.util.List;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/notifications")
@CrossOrigin(origins = {"http://localhost:5173", "http://127.0.0.1:5173"})
public class NotificationController {

    private final NotificationListener listener;

    public NotificationController(NotificationListener listener) {
        this.listener = listener;
    }

    @GetMapping
    public List<NotificationRecord> recent() {
        return listener.getRecent();
    }

    @GetMapping("/order/{orderId}")
    public List<NotificationRecord> byOrder(@PathVariable String orderId) {
        return listener.getByOrderId(orderId);
    }
}
