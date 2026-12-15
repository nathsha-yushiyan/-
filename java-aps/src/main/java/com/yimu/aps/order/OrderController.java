package com.yimu.aps.order;

import com.yimu.aps.common.PageResponse;
import com.yimu.aps.order.OrderDtos.CreateRequest;
import com.yimu.aps.order.OrderDtos.DetailView;
import com.yimu.aps.order.OrderDtos.SummaryRow;
import com.yimu.aps.order.OrderDtos.UpdateRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/orders")
public class OrderController {
    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    @GetMapping
    public PageResponse<SummaryRow> page(@ModelAttribute OrderQuery query) {
        return orderService.page(query);
    }

    @GetMapping("/{id}")
    public DetailView detail(@PathVariable long id) {
        return orderService.detail(id);
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('PLANNER','ADMIN')")
    @ResponseStatus(HttpStatus.CREATED)
    public DetailView create(@Valid @RequestBody CreateRequest request) {
        return orderService.create(request);
    }

    @PutMapping("/{id}/delivery")
    @PreAuthorize("hasAnyRole('PLANNER','ADMIN')")
    public DetailView updateDelivery(
            @PathVariable long id,
            @Valid @RequestBody UpdateRequest request
    ) {
        return orderService.updateDeliveryAndQty(id, request);
    }
}
