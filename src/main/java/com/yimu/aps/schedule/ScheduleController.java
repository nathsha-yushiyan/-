package com.yimu.aps.schedule;

import com.yimu.aps.schedule.ReplanDtos.FailureRequest;
import com.yimu.aps.schedule.ReplanDtos.ReplanView;
import com.yimu.aps.schedule.ReplanDtos.UrgentRequest;
import com.yimu.aps.schedule.ScheduleDtos.RunView;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/schedule")
public class ScheduleController {
    private final ScheduleService scheduleService;

    public ScheduleController(ScheduleService scheduleService) {
        this.scheduleService = scheduleService;
    }

    @PostMapping("/run")
    public RunView run() {
        return scheduleService.run();
    }

    @PostMapping("/replan/urgent")
    public ReplanView urgent(@RequestBody UrgentRequest request) {
        return scheduleService.urgent(request);
    }

    @PostMapping("/replan/failure")
    public ReplanView failure(@RequestBody FailureRequest request) {
        return scheduleService.failure(request);
    }

    @GetMapping("/runs")
    public List<ScheduleHistoryDtos.RunSummary> runs() {
        return scheduleService.recentRuns();
    }

    @GetMapping("/runs/{runId}")
    public ScheduleHistoryDtos.RunDetail run(@PathVariable long runId) {
        return scheduleService.runDetail(runId);
    }
}
