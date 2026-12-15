package pt.emlinha.live.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static pt.emlinha.live.internal.TestTrips.DATE;
import static pt.emlinha.live.internal.TestTrips.OPERATOR;
import static pt.emlinha.live.internal.TestTrips.PLAN;
import static pt.emlinha.live.internal.TestTrips.SCHEDULES;
import static pt.emlinha.live.internal.TestTrips.time;

import org.junit.jupiter.api.Test;

class DelayEstimatorTest {

    private int delay(double progress, String observedAt) {
        return DelayEstimator.delaySeconds(OPERATOR, DATE, PLAN.stops(), progress, time(observedAt), SCHEDULES);
    }

    @Test
    void interpolatesBetweenStops() {
        assertEquals(0, delay(500, "08:02:30"));
        assertEquals(120, delay(500, "08:04:30"));
    }

    @Test
    void clampsToFirstDepartureBeforeFirstStop() {
        assertEquals(60, delay(-10, "08:01:00"));
    }

    @Test
    void earlyBusWaitingAtTheTerminalIsNeverAhead() {
        assertEquals(0, delay(-10, "07:50:00"));
        assertEquals(0, delay(0, "07:50:00"));
        assertEquals(60, delay(0, "08:01:00"));
    }

    @Test
    void clampsToLastArrivalBeyondLastStop() {
        assertEquals(90, delay(2300, "08:11:30"));
    }

    @Test
    void nextStopIsFirstStrictlyAhead() {
        assertEquals("s3", DelayEstimator.nextStop(PLAN.stops(), 1000).stopGtfsId());
        assertEquals(null, DelayEstimator.nextStop(PLAN.stops(), 2000));
    }
}
