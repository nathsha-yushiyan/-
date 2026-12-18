package com.machining.aps.schedule;

import com.machining.aps.schedule.ScheduleModels.ResourceInterval;
import com.machining.aps.schedule.ScheduleModels.WorkWindow;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** Internal 30-minute (or configured slot) resource calendar. */
final class SlotCalendar {
    final long[] times;
    final int[] runLength;

    private SlotCalendar(long[] times, int[] runLength) {
        this.times = times;
        this.runLength = runLength;
    }

    static SlotCalendar build(List<WorkWindow> windows, int slotMinutes) {
        TreeSet<Long> uniqueTimes = new TreeSet<>();
        for (WorkWindow window : windows) {
            long start = Scheduler.minute(window.startAt());
            long end = Scheduler.minute(window.endAt());
            for (long t = start; t + slotMinutes <= end; t += slotMinutes) {
                uniqueTimes.add(t);
            }
        }
        long[] times = uniqueTimes.stream().mapToLong(Long::longValue).toArray();
        int[] runs = new int[times.length];
        if (times.length > 0) {
            Arrays.fill(runs, 1);
            for (int i = times.length - 2; i >= 0; i--) {
                if (times[i + 1] - times[i] == slotMinutes) {
                    runs[i] = runs[i + 1] + 1;
                }
            }
        }
        return new SlotCalendar(times, runs);
    }

    /**
     * Base shift windows apply to every resource. Resource-specific overtime only opens
     * slots for the matching machine/person, so another idle resource cannot use it by mistake.
     */
    byte[][] availabilityBlocked(int resourceCount, Map<String, Integer> index,
                                 List<WorkWindow> baseWindows,
                                 List<ResourceInterval> overtime, int slot) {
        boolean[] baseAvailable = new boolean[times.length];
        for (WorkWindow window : baseWindows) {
            markAvailable(baseAvailable, window.startAt(), window.endAt(), slot);
        }
        byte[][] blocked = new byte[resourceCount][times.length];
        for (int ri = 0; ri < resourceCount; ri++) {
            for (int i = 0; i < times.length; i++) {
                if (!baseAvailable[i]) {
                    blocked[ri][i] = 1;
                }
            }
        }
        if (overtime != null) {
            for (ResourceInterval interval : overtime) {
                Integer ri = index.get(interval.resourceCode());
                if (ri == null) {
                    continue;
                }
                long start = Scheduler.minute(interval.startAt());
                long end = Scheduler.minute(interval.endAt());
                for (int i = 0; i < times.length; i++) {
                    if (times[i] < end && times[i] + slot > start) {
                        blocked[ri][i] = 0;
                    }
                }
            }
        }
        return blocked;
    }

    void blockIntervals(byte[][] blocked, Map<String, Integer> index,
                         List<ResourceInterval> intervals, int slot) {
        for (ResourceInterval interval : intervals) {
            Integer ri = index.get(interval.resourceCode());
            if (ri == null) {
                continue;
            }
            long start = Scheduler.minute(interval.startAt());
            long end = Scheduler.minute(interval.endAt());
            for (int i = 0; i < times.length; i++) {
                if (times[i] < end && times[i] + slot > start) {
                    blocked[ri][i] = 1;
                }
            }
        }
    }

    private void markAvailable(boolean[] available, LocalDateTime startAt,
                               LocalDateTime endAt, int slot) {
        long start = Scheduler.minute(startAt);
        long end = Scheduler.minute(endAt);
        for (int i = 0; i < times.length; i++) {
            if (times[i] < end && times[i] + slot > start) {
                available[i] = true;
            }
        }
    }

    Candidate find(
            byte[] machineBusy,
            byte[] personBusy,
            byte[] machineBlocked,
            byte[] personBlocked,
            long earliest,
            int slotCount,
            int machineIndex,
            int personIndex,
            boolean preferred
    ) {
        int i = lowerBound(times, earliest);
        for (; i < times.length; i++) {
            if (runLength[i] < slotCount) {
                continue;
            }
            boolean ok = true;
            for (int k = 0; k < slotCount; k++) {
                int j = i + k;
                if (machineBusy[j] != 0 || personBusy[j] != 0
                        || machineBlocked[j] != 0 || personBlocked[j] != 0) {
                    ok = false;
                    break;
                }
            }
            if (ok) {
                return new Candidate(
                        machineIndex, personIndex, i, i + slotCount - 1,
                        times[i], times[i + slotCount - 1], preferred);
            }
        }
        return null;
    }

    static int lowerBound(long[] values, long target) {
        int lo = 0;
        int hi = values.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (values[mid] < target) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    record Candidate(
            int machineIndex,
            int personIndex,
            int startIndex,
            int endIndex,
            long start,
            long end,
            boolean preferred
    ) {
    }
}
