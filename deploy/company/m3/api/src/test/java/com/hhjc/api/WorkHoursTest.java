package com.hhjc.api;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkHoursTest {
    static final ZoneId CST = ZoneId.of("Asia/Shanghai");

    static Instant at(int y, int m, int d, int h, int min) {
        return ZonedDateTime.of(y, m, d, h, min, 0, 0, CST).toInstant();
    }

    @Test
    void weekdayBoundaries() {
        WorkHours wh = new WorkHours("08:00", "20:00", "Asia/Shanghai", Clock.fixed(at(2026, 12, 21, 12, 0), CST));
        assertFalse(wh.isOffHours(at(2026, 12, 21, 8, 0)));
        assertFalse(wh.isOffHours(at(2026, 12, 21, 19, 59)));
        assertTrue(wh.isOffHours(at(2026, 12, 21, 7, 59)));
        assertTrue(wh.isOffHours(at(2026, 12, 21, 20, 0)));
    }

    @Test
    void weekendIsAlwaysOffHours() {
        WorkHours wh = new WorkHours("08:00", "20:00", "Asia/Shanghai", Clock.fixed(at(2026, 12, 26, 10, 0), CST));
        assertTrue(wh.isOffHours(at(2026, 12, 26, 10, 0)));
    }

    @Test
    void equalStartAndEndMeansAlwaysOffHours() {
        WorkHours wh = new WorkHours("00:00", "00:00", "Asia/Shanghai", Clock.fixed(at(2026, 12, 21, 10, 0), CST));
        assertTrue(wh.isOffHours(at(2026, 12, 21, 10, 0)));
    }

    @Test
    void startAfterEndIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new WorkHours("20:00", "08:00", "Asia/Shanghai", Clock.systemUTC()));
    }
}
