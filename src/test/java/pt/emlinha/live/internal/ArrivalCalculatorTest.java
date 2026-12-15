package pt.emlinha.live.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import pt.emlinha.ingestion.ArrivalEstimate;
import pt.emlinha.ingestion.ArrivalEstimatesReported;
import pt.emlinha.live.ArrivalView;
import pt.emlinha.live.VehicleState;
import pt.emlinha.network.ScheduledCall;
import pt.emlinha.shared.Confidence;
import pt.emlinha.shared.PublicId;

class ArrivalCalculatorTest {

    private static final PublicId STOP = new PublicId(TestTrips.OPERATOR, "s2");
    private static final Instant NOW = TestTrips.time("08:00:00");
    private static final Instant SCHEDULED = TestTrips.time("08:05:00");

    private final ArrivalCalculator calculator = new ArrivalCalculator();

    @Test
    void explicitEstimateWins() {
        ArrivalEstimate estimate = new ArrivalEstimate("t1", TestTrips.DATE, 2, null, null, 90, false);
        VehicleState vehicle = vehicle(1500.0, 300);

        List<ArrivalView> arrivals = calculate(List.of(call("t1", 2, SCHEDULED)), reported(NOW.minusSeconds(10), estimate),
                vehicle);

        assertThat(arrivals).singleElement().satisfies(view -> {
            assertThat(view.expectedAt()).isEqualTo(SCHEDULED.plusSeconds(90));
            assertThat(view.live()).isTrue();
            assertThat(view.delaySeconds()).isEqualTo(90);
            assertThat(view.dataAgeSeconds()).isEqualTo(10L);
        });
    }

    @Test
    void explicitArrivalDerivesDelayAndMatchesByStopRef() {
        Instant arrival = SCHEDULED.plusSeconds(45);
        ArrivalEstimate estimate = new ArrivalEstimate("t1", null, null, "s2", arrival, null, false);

        List<ArrivalView> arrivals = calculate(List.of(call("t1", 2, SCHEDULED)), reported(NOW, estimate), null);

        assertThat(arrivals).singleElement().satisfies(view -> {
            assertThat(view.expectedAt()).isEqualTo(arrival);
            assertThat(view.delaySeconds()).isEqualTo(45);
        });
    }

    @Test
    void estimateWithoutArrivalNorDelayFallsThroughToVehicle() {
        ArrivalEstimate estimate = new ArrivalEstimate("t1", TestTrips.DATE, 2, null, null, null, false);

        List<ArrivalView> arrivals = calculate(List.of(call("t1", 2, SCHEDULED)), reported(NOW, estimate),
                vehicle(500.0, 60));

        assertThat(arrivals).singleElement().satisfies(view -> {
            assertThat(view.expectedAt()).isEqualTo(SCHEDULED.plusSeconds(60));
            assertThat(view.delaySeconds()).isEqualTo(60);
        });
    }

    @Test
    void skippedStopIsExcluded() {
        ArrivalEstimate estimate = new ArrivalEstimate("t1", TestTrips.DATE, 2, null, null, null, true);

        assertThat(calculate(List.of(call("t1", 2, SCHEDULED)), reported(NOW, estimate), null)).isEmpty();
    }

    @Test
    void estimateForOtherServiceDateOrSequenceDoesNotMatch() {
        ArrivalEstimate otherDate = new ArrivalEstimate("t1", TestTrips.DATE.plusDays(1), 2, null, null, 90, false);
        ArrivalEstimate otherSequence = new ArrivalEstimate("t1", TestTrips.DATE, 3, null, null, 90, false);

        List<ArrivalView> arrivals = calculate(List.of(call("t1", 2, SCHEDULED)),
                reported(NOW, otherDate, otherSequence), null);

        assertThat(arrivals).singleElement().satisfies(view -> assertThat(view.live()).isFalse());
    }

    @Test
    void liveVehicleDelayApplied() {
        List<ArrivalView> arrivals = calculate(List.of(call("t1", 2, SCHEDULED)), null, vehicle(500.0, 120));

        assertThat(arrivals).singleElement().satisfies(view -> {
            assertThat(view.expectedAt()).isEqualTo(SCHEDULED.plusSeconds(120));
            assertThat(view.live()).isTrue();
            assertThat(view.delaySeconds()).isEqualTo(120);
            assertThat(view.dataAgeSeconds()).isEqualTo(5L);
        });
    }

    @Test
    void liveVehicleWithoutDelayIsScheduledNotLive() {
        List<ArrivalView> arrivals = calculate(List.of(call("t1", 2, SCHEDULED)), null, vehicle(500.0, null));

        assertThat(arrivals).singleElement().satisfies(view -> {
            assertThat(view.expectedAt()).isEqualTo(SCHEDULED);
            assertThat(view.live()).isFalse();
            assertThat(view.delaySeconds()).isNull();
            assertThat(view.dataAgeSeconds()).isNull();
        });
    }

    @Test
    void vehicleWithoutDelayThatAlreadyPassedStopStillExcludesCall() {
        assertThat(calculate(List.of(call("t1", 2, SCHEDULED)), null, vehicle(1000.0, null))).isEmpty();
    }

    @Test
    void liveVehicleWithoutProgressUsesDelayWithoutPassedCheck() {
        List<ArrivalView> arrivals = calculate(List.of(call("t1", 2, SCHEDULED)), null, vehicle(null, 30));

        assertThat(arrivals).singleElement()
                .satisfies(view -> assertThat(view.expectedAt()).isEqualTo(SCHEDULED.plusSeconds(30)));
    }

    @Test
    void vehicleAlreadyPastStopExcludesCall() {
        assertThat(calculate(List.of(call("t1", 2, SCHEDULED)), null, vehicle(1000.0, 0))).isEmpty();
        assertThat(calculate(List.of(call("t1", 2, SCHEDULED)), null, vehicle(1500.0, 0))).isEmpty();
    }

    @Test
    void cancelledTripExcluded() {
        ArrivalEstimatesReported report = new ArrivalEstimatesReported(1, TestTrips.OPERATOR, NOW, Set.of("t1"),
                List.of());

        assertThat(calculate(List.of(call("t1", 2, SCHEDULED), call("t2", 2, SCHEDULED)), report, null))
                .extracting(view -> view.call().tripId().localId()).containsExactly("t2");
    }

    @Test
    void scheduledWhenNoLiveData() {
        List<ArrivalView> arrivals = calculate(List.of(call("t1", 2, SCHEDULED)), null, null);

        assertThat(arrivals).singleElement().satisfies(view -> {
            assertThat(view.expectedAt()).isEqualTo(SCHEDULED);
            assertThat(view.live()).isFalse();
            assertThat(view.delaySeconds()).isNull();
            assertThat(view.dataAgeSeconds()).isNull();
        });
    }

    @Test
    void staleEstimatesIgnoredAfter120s() {
        ArrivalEstimate estimate = new ArrivalEstimate("t1", TestTrips.DATE, 2, null, null, 90, false);
        ArrivalEstimatesReported cancelling = new ArrivalEstimatesReported(1, TestTrips.OPERATOR,
                NOW.minusSeconds(121), Set.of("t1"), List.of(estimate));
        ArrivalEstimatesReported edge = new ArrivalEstimatesReported(1, TestTrips.OPERATOR,
                NOW.minusSeconds(120), Set.of(), List.of(estimate));

        assertThat(calculate(List.of(call("t1", 2, SCHEDULED)), cancelling, null)).singleElement()
                .satisfies(view -> assertThat(view.live()).isFalse());
        assertThat(calculate(List.of(call("t1", 2, SCHEDULED)), edge, null)).singleElement()
                .satisfies(view -> assertThat(view.live()).isTrue());
    }

    @Test
    void callsExpectedBeforeNowAreExcluded() {
        ScheduledCall early = call("t1", 2, NOW.minusSeconds(1));
        ScheduledCall exactlyNow = call("t2", 2, NOW);

        assertThat(calculate(List.of(early, exactlyNow), null, null))
                .extracting(view -> view.call().tripId().localId()).containsExactly("t2");
    }

    @Test
    void lateBusStaysListedAfterItsScheduledTime() {
        ScheduledCall call = call("t1", 2, NOW.minus(Duration.ofMinutes(8)));

        assertThat(calculate(List.of(call), null, vehicle(500.0, 600))).singleElement().satisfies(view -> {
            assertThat(view.expectedAt()).isEqualTo(NOW.plus(Duration.ofMinutes(2)));
            assertThat(view.live()).isTrue();
        });
    }

    @Test
    void scheduledOnlyCallFromThePastIsNotListed() {
        assertThat(calculate(List.of(call("t1", 2, NOW.minus(Duration.ofMinutes(8)))), null, null)).isEmpty();
    }

    @Test
    void staleVehicleObservationFallsBackToTimetable() {
        VehicleState stale = vehicle(500.0, 300, NOW.minusSeconds(121));
        VehicleState edge = vehicle(500.0, 300, NOW.minusSeconds(120));

        assertThat(calculate(List.of(call("t1", 2, SCHEDULED)), null, stale)).singleElement().satisfies(view -> {
            assertThat(view.live()).isFalse();
            assertThat(view.expectedAt()).isEqualTo(SCHEDULED);
        });
        assertThat(calculate(List.of(call("t1", 2, SCHEDULED)), null, edge)).singleElement()
                .satisfies(view -> assertThat(view.live()).isTrue());
    }

    @Test
    void sortsByExpectedAtThenTripAndLimitsToTwenty() {
        List<ScheduledCall> calls = new java.util.ArrayList<>();
        for (int i = 0; i < 25; i++) {
            calls.add(call("t" + String.format("%02d", 24 - i), 2, NOW.plus(Duration.ofMinutes(i / 2))));
        }

        List<ArrivalView> arrivals = calculate(calls, null, null);

        assertThat(arrivals).hasSize(20);
        assertThat(arrivals).extracting(ArrivalView::expectedAt).isSorted();
        assertThat(arrivals.get(0).call().tripId().localId()).isEqualTo("t23");
        assertThat(arrivals.get(1).call().tripId().localId()).isEqualTo("t24");
    }

    private List<ArrivalView> calculate(List<ScheduledCall> calls, @Nullable ArrivalEstimatesReported estimates,
                                        @Nullable VehicleState vehicle) {
        Function<ScheduledCall, Optional<VehicleState>> vehicleOf = call -> Optional.ofNullable(vehicle);
        return calculator.calculate(STOP, calls, Optional.ofNullable(estimates), vehicleOf,
                tripId -> Optional.of(TestTrips.PLAN), NOW);
    }

    private static ArrivalEstimatesReported reported(Instant feedTime, ArrivalEstimate... estimates) {
        return new ArrivalEstimatesReported(1, TestTrips.OPERATOR, feedTime, Set.of(), List.of(estimates));
    }

    private static ScheduledCall call(String trip, int sequence, Instant scheduledArrival) {
        return new ScheduledCall(new PublicId(TestTrips.OPERATOR, trip), new PublicId(TestTrips.OPERATOR, "l1"),
                "Centro", TestTrips.DATE, sequence, scheduledArrival, scheduledArrival, "Fim");
    }

    private static VehicleState vehicle(@Nullable Double progress, @Nullable Integer delay) {
        return vehicle(progress, delay, NOW.minusSeconds(5));
    }

    private static VehicleState vehicle(@Nullable Double progress, @Nullable Integer delay, Instant observedAt) {
        return new VehicleState("cm:bus", TestTrips.OPERATOR, new PublicId(TestTrips.OPERATOR, "l1"),
                new PublicId(TestTrips.OPERATOR, "t1"), TestTrips.DATE, TestTrips.at(500), null,
                observedAt, new Confidence(0.8), progress, delay, "s2", 1);
    }
}
