package pt.emlinha.live.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static pt.emlinha.live.internal.TestTrips.DATE;
import static pt.emlinha.live.internal.TestTrips.OPERATOR;
import static pt.emlinha.live.internal.TestTrips.PLAN;
import static pt.emlinha.live.internal.TestTrips.SCHEDULES;
import static pt.emlinha.live.internal.TestTrips.time;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class PassageDetectorTest {

    @Test
    void interpolatesPassageTimeAndDelay() {
        var passages = PassageDetector.detect(OPERATOR, DATE, PLAN.stops(), 900, time("08:04:00"),
                1100, time("08:05:00"), SCHEDULES);
        assertEquals(1, passages.size());
        assertEquals("s2", passages.get(0).stop().stopGtfsId());
        assertEquals(time("08:04:30"), passages.get(0).passedAt());
        assertEquals(-30, passages.get(0).delaySeconds());
    }

    @Test
    void truncatesToWholeSeconds() {
        var passages = PassageDetector.detect(OPERATOR, DATE, PLAN.stops(), 900, time("08:04:00"),
                1100, Instant.parse("2026-12-15T08:04:03.900Z"), SCHEDULES);
        assertEquals(time("08:04:01"), passages.get(0).passedAt());
    }

    @Test
    void stopAtPreviousProgressWasAlreadyPassed() {
        assertTrue(PassageDetector.detect(OPERATOR, DATE, PLAN.stops(), 1000, time("08:05:00"),
                1100, time("08:05:30"), SCHEDULES).isEmpty());
    }

    @Test
    void reportsEveryStopCrossedInOneStep() {
        assertEquals(2, PassageDetector.detect(OPERATOR, DATE, PLAN.stops(), 500, time("08:02:00"),
                2100, time("08:10:00"), SCHEDULES).size());
    }
}
