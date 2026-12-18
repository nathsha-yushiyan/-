package com.machining.aps.outsourcing;

import com.machining.aps.quality.QualityDtos.CreateInspectionRequest;
import com.machining.aps.quality.QualityDtos.InspectionView;
import com.machining.aps.quality.QualityDtos.OrderContext;
import com.machining.aps.quality.QualityDtos.OrderOption;
import com.machining.aps.outsourcing.OutsourcingDtos.CostRequest;
import com.machining.aps.outsourcing.OutsourcingDtos.CreateOrderRequest;
import com.machining.aps.outsourcing.OutsourcingDtos.EventRequest;
import com.machining.aps.outsourcing.OutsourcingDtos.OrderView;
import com.machining.aps.outsourcing.OutsourcingDtos.VendorRequest;
import com.machining.aps.outsourcing.OutsourcingDtos.VendorView;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/outsourcing")
public class OutsourcingController {
    private final OutsourcingService outsourcingService;

    public OutsourcingController(OutsourcingService outsourcingService) {
        this.outsourcingService = outsourcingService;
    }

    @GetMapping("/vendors")
    @PreAuthorize("hasAuthority('PERM_outsourcing:view')")
    public List<VendorView> vendors(@RequestParam(defaultValue = "false") boolean includeInactive,
                                    @RequestParam(required = false) String keyword) {
        return outsourcingService.vendors(includeInactive, keyword);
    }

    @PostMapping("/vendors")
    @PreAuthorize("hasAuthority('PERM_outsourcing:edit')")
    @ResponseStatus(HttpStatus.CREATED)
    public VendorView createVendor(@Valid @RequestBody VendorRequest request) {
        return outsourcingService.createVendor(request);
    }

    @PutMapping("/vendors/{id}")
    @PreAuthorize("hasAuthority('PERM_outsourcing:edit')")
    public VendorView updateVendor(@PathVariable long id,
                                   @Valid @RequestBody VendorRequest request) {
        return outsourcingService.updateVendor(id, request);
    }

    @PostMapping("/vendors/{id}/deactivate")
    @PreAuthorize("hasAuthority('PERM_outsourcing:edit')")
    public VendorView deactivateVendor(@PathVariable long id) {
        return outsourcingService.deactivateVendor(id);
    }

    @GetMapping("/orders/options")
    @PreAuthorize("hasAuthority('PERM_outsourcing:view')")
    public List<OrderOption> orderOptions(@RequestParam(required = false) String keyword,
                                          @RequestParam(defaultValue = "50") int limit) {
        return outsourcingService.orderOptions(keyword, limit);
    }

    @GetMapping("/orders/context/{orderId}")
    @PreAuthorize("hasAuthority('PERM_outsourcing:view')")
    public OrderContext orderContext(@PathVariable long orderId) {
        return outsourcingService.orderContext(orderId);
    }

    @GetMapping("/orders")
    @PreAuthorize("hasAuthority('PERM_outsourcing:view')")
    public List<OrderView> orders(@RequestParam(required = false) Long orderId,
                                  @RequestParam(required = false) Long lotId,
                                  @RequestParam(required = false) Long orderOperationId,
                                  @RequestParam(required = false) Long vendorId,
                                  @RequestParam(required = false) String status,
                                  @RequestParam(required = false) String productionNo,
                                  @RequestParam(defaultValue = "200") int limit) {
        return outsourcingService.orders(orderId, lotId, orderOperationId, vendorId,
                status, productionNo, limit);
    }

    @GetMapping("/orders/{id}")
    @PreAuthorize("hasAuthority('PERM_outsourcing:view')")
    public OrderView get(@PathVariable long id) {
        return outsourcingService.get(id);
    }

    @PostMapping("/orders")
    @PreAuthorize("hasAuthority('PERM_outsourcing:edit')")
    @ResponseStatus(HttpStatus.CREATED)
    public OrderView createOrder(@Valid @RequestBody CreateOrderRequest request) {
        return outsourcingService.createOrder(request);
    }

    @PostMapping("/orders/{id}/send")
    @PreAuthorize("hasAuthority('PERM_outsourcing:edit')")
    public OrderView send(@PathVariable long id, @RequestBody(required = false) EventRequest request) {
        return outsourcingService.send(id, request == null ? new EventRequest(null, null, null, null) : request);
    }

    @PostMapping("/orders/{id}/return")
    @PreAuthorize("hasAuthority('PERM_outsourcing:edit')")
    public OrderView doReturn(@PathVariable long id,
                              @RequestBody(required = false) EventRequest request) {
        return outsourcingService.doReturn(id,
                request == null ? new EventRequest(null, null, null, null) : request);
    }

    @PostMapping("/orders/{id}/accept")
    @PreAuthorize("hasAuthority('PERM_outsourcing:edit')")
    public OrderView accept(@PathVariable long id,
                            @RequestBody(required = false) EventRequest request) {
        return outsourcingService.recordEvent(id, "ACCEPTED",
                request == null ? new EventRequest(null, null, null, null) : request);
    }

    @PostMapping("/orders/{id}/events")
    @PreAuthorize("hasAuthority('PERM_outsourcing:edit')")
    public OrderView event(@PathVariable long id, @Valid @RequestBody EventRequest request) {
        return outsourcingService.recordEvent(id, request.eventType(), request);
    }

    @PostMapping("/orders/{id}/commercial")
    @PreAuthorize("hasAuthority('PERM_outsourcing:edit')")
    public OrderView commercial(@PathVariable long id, @Valid @RequestBody CostRequest request) {
        return outsourcingService.updateCommercial(id, request);
    }

    @PostMapping("/orders/{id}/return-inspection")
    @PreAuthorize("hasAuthority('PERM_quality:inspect')")
    @ResponseStatus(HttpStatus.CREATED)
    public InspectionView returnInspection(@PathVariable long id,
                                           @Valid @RequestBody CreateInspectionRequest request) {
        return outsourcingService.createReturnInspection(id, request);
    }
}
