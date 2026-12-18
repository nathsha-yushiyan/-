package com.machining.aps.common;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

/** Business timestamps stay wall-clock local times; they are not converted to UTC. */
@Component
public class BusinessClock {
    private final ZoneId zoneId;

    public BusinessClock(@Value("${app.time-zone:Asia/Shanghai}") String timeZone) {
        this.zoneId = ZoneId.of(timeZone);
    }

    public LocalDateTime now() {
        return LocalDateTime.now(zoneId).truncatedTo(ChronoUnit.MINUTES);
    }

    public ZoneId zoneId() {
        return zoneId;
    }
}
