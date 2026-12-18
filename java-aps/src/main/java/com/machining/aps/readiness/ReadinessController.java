package com.machining.aps.readiness;

import com.machining.aps.readiness.ReadinessDtos.MetaView;
import com.machining.aps.readiness.ReadinessDtos.PageView;
import com.machining.aps.readiness.ReadinessDtos.ReadinessView;
import com.machining.aps.readiness.ReadinessDtos.UpdateRequest;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/readiness")
public class ReadinessController {
    private final ReadinessService readinessService;

    public ReadinessController(ReadinessService readinessService) {
        this.readinessService = readinessService;
    }

    @GetMapping({"", "/orders"})
    @PreAuthorize("hasAuthority('PERM_readiness:view')")
    public PageView page(@ModelAttribute ReadinessQuery query) {
        return readinessService.page(query);
    }

    @GetMapping("/meta")
    @PreAuthorize("hasAuthority('PERM_readiness:view')")
    public MetaView meta() {
        return readinessService.meta();
    }

    @PutMapping({"/orders/{orderId}", "/{orderId}"})
    @PreAuthorize("hasAuthority('PERM_readiness:edit')")
    public ReadinessView updatePut(@PathVariable long orderId,
                                   @Valid @RequestBody UpdateRequest request) {
        return readinessService.update(orderId, request);
    }

    @PostMapping({"/orders/{orderId}", "/{orderId}"})
    @PreAuthorize("hasAuthority('PERM_readiness:edit')")
    public ReadinessView updatePost(@PathVariable long orderId,
                                    @Valid @RequestBody UpdateRequest request) {
        return readinessService.update(orderId, request);
    }
}
