package com.hhjc.api;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

@Component
public class WorkHours {
    private final LocalTime start;
    private final LocalTime end;
    private final ZoneId zone;
    private final Clock clock;

    public WorkHours(@Value("${hhjc.work-hours.start:08:00}") String start,
                     @Value("${hhjc.work-hours.end:20:00}") String end,
                     @Value("${hhjc.work-hours.timezone:Asia/Shanghai}") String timezone,
                     Clock clock) {
        this.start = LocalTime.parse(start);
        this.end = LocalTime.parse(end);
        if (this.start.isAfter(this.end)) {
            throw new IllegalArgumentException("work-hours start must not be after end");
        }
        this.zone = ZoneId.of(timezone);
        this.clock = clock;
    }

    public boolean isOffHours() {
        return isOffHours(clock.instant());
    }

    public boolean isOffHours(Instant instant) {
        ZonedDateTime at = instant.atZone(zone);
        DayOfWeek day = at.getDayOfWeek();
        if (day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY) return true;
        if (start.equals(end)) return true;
        LocalTime time = at.toLocalTime();
        return !(!time.isBefore(start) && time.isBefore(end));
    }
}
