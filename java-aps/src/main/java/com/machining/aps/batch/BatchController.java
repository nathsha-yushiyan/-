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
@RequestMapping("/api/batches")
@PreAuthorize("hasAuthority('PERM_batch:view')")
public class BatchController {
    private final BatchService batchService;

    public BatchController(BatchService batchService) {
        this.batchService = batchService;
    }

    @GetMapping
    public List<BatchDtos.LotView> lots(@RequestParam long orderId) {
        return batchService.lots(orderId);
    }

    @PostMapping("/orders/{orderId}/split")
    @PreAuthorize("hasAuthority('PERM_batch:edit')")
    public BatchDtos.LotView split(@PathVariable long orderId,
                                  @Valid @RequestBody BatchDtos.SplitLotRequest request) {
        return batchService.split(orderId, request);
    }
}
