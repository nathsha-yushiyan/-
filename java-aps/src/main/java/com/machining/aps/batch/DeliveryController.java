package com.machining.aps.batch;

import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/deliveries")
@PreAuthorize("hasAuthority('PERM_delivery:view')")
public class DeliveryController {
    private final BatchService batchService;

    public DeliveryController(BatchService batchService) {
        this.batchService = batchService;
    }

    @GetMapping
    public List<BatchDtos.DeliveryView> deliveries(@RequestParam(required = false) Long orderId) {
        return batchService.deliveries(orderId);
    }

    @PostMapping("/orders/{orderId}")
    @PreAuthorize("hasAuthority('PERM_delivery:edit')")
    public BatchDtos.DeliveryView create(@PathVariable long orderId,
                                         @Valid @RequestBody BatchDtos.CreateDeliveryRequest request) {
        return batchService.createDelivery(orderId, request);
    }

    @PostMapping("/{id}/ship")
    @PreAuthorize("hasAuthority('PERM_delivery:edit')")
    public BatchDtos.DeliveryView ship(@PathVariable long id,
                                       @Valid @RequestBody BatchDtos.ShipRequest request) {
        return batchService.ship(id, request);
    }

    @PostMapping("/{id}/receive")
    @PreAuthorize("hasAuthority('PERM_delivery:edit')")
    public BatchDtos.DeliveryView receive(@PathVariable long id,
                                          @Valid @RequestBody BatchDtos.ReceiveRequest request) {
        return batchService.receive(id, request);
    }
}
