package pt.emlinha.passenger.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import pt.emlinha.api.model.Vehicle;
import pt.emlinha.live.VehicleRemoved;
import pt.emlinha.live.VehicleState;
import pt.emlinha.live.VehicleStateChanged;
import pt.emlinha.shared.Confidence;
import pt.emlinha.shared.GeoPoint;
import pt.emlinha.shared.PublicId;
import pt.emlinha.shared.StreamCapacityExceededException;

class VehicleStreamHubTest {

    private static final PublicId LINE = new PublicId("mobilis", "r1");
    private static final PublicId OTHER_LINE = new PublicId("mobilis", "r2");
    private static final GeoPoint INSIDE = new GeoPoint(39.745, -8.805);
    private static final GeoPoint OUTSIDE = new GeoPoint(39.9, -8.1);
    private static final BoundingBox BOX = new BoundingBox(-8.81, 39.74, -8.80, 39.75);
    private static final Instant START = Instant.parse("2026-12-15T08:00:00Z");

    private final SettableClock clock = new SettableClock(START);
    private final List<FakeEmitter> emitters = new CopyOnWriteArrayList<>();
    private VehicleStreamHub hub;

    @BeforeEach
    void createHub() {
        hub = hubWithLimit(10);
    }

    @AfterEach
    void closeHub() {
        hub.close();
    }

    @Test
    void throttlesSameVehicleWithin5s() {
        FakeEmitter emitter = lineSubscription();

        hub.onVehicleStateChanged(changed("bus-1", LINE, INSIDE));
        clock.set(START.plusSeconds(4));
        hub.onVehicleStateChanged(changed("bus-1", LINE, INSIDE));
        clock.set(START.plusSeconds(5));
        hub.onVehicleStateChanged(changed("bus-1", LINE, INSIDE));

        await().atMost(Duration.ofSeconds(5)).until(() -> emitter.sent().size() == 2);
        assertThat(emitter.sent()).allSatisfy(event -> assertThat(event).contains("event:vehicle\n"));
    }

    @Test
    void throttleIsPerVehicle() {
        FakeEmitter emitter = lineSubscription();

        hub.onVehicleStateChanged(changed("bus-1", LINE, INSIDE));
        hub.onVehicleStateChanged(changed("bus-2", LINE, INSIDE));

        await().atMost(Duration.ofSeconds(5)).until(() -> emitter.sent().size() == 2);
    }

    @Test
    void removalBypassesThrottleAndClearsIt() {
        FakeEmitter emitter = lineSubscription();

        hub.onVehicleStateChanged(changed("bus-1", LINE, INSIDE));
        hub.onVehicleRemoved(removed("bus-1", LINE, INSIDE));
        hub.onVehicleStateChanged(changed("bus-1", LINE, INSIDE));

        await().atMost(Duration.ofSeconds(5)).until(() -> emitter.sent().size() == 3);
        assertThat(emitter.sent().get(1)).contains("event:vehicle-removed\n").contains("mobilis:bus-1");
    }

    @Test
    void bboxSubscriptionReceivesOnlyInsideBox() {
        FakeEmitter emitter = bboxSubscription();

        hub.onVehicleStateChanged(changed("outside", LINE, OUTSIDE));
        hub.onVehicleStateChanged(changed("inside", LINE, INSIDE));

        await().atMost(Duration.ofSeconds(5)).until(() -> emitter.sent().size() == 1);
        assertThat(emitter.sent().getFirst()).contains("mobilis:inside");
    }

    @Test
    void lineSubscriptionIgnoresOtherLines() {
        FakeEmitter emitter = lineSubscription();

        hub.onVehicleStateChanged(changed("other", OTHER_LINE, INSIDE));
        hub.onVehicleStateChanged(changed("mine", LINE, INSIDE));

        await().atMost(Duration.ofSeconds(5)).until(() -> emitter.sent().size() == 1);
        assertThat(emitter.sent().getFirst()).contains("mobilis:mine");
    }

    @Test
    void bboxSubscriptionLearnsRemovalOfVehicleItWasShownEvenIfLastPositionIsOutside() {
        FakeEmitter emitter = bboxSubscription();

        hub.onVehicleStateChanged(changed("bus-1", LINE, INSIDE));
        hub.onVehicleRemoved(removed("bus-1", LINE, OUTSIDE));
        hub.onVehicleRemoved(removed("stranger", LINE, OUTSIDE));

        await().atMost(Duration.ofSeconds(5)).until(() -> emitter.sent().size() == 2);
        assertThat(emitter.sent().get(1)).contains("event:vehicle-removed\n").contains("mobilis:bus-1");
    }

    @Test
    void removalReachesLineSubscriptionByLine() {
        FakeEmitter emitter = lineSubscription();

        hub.onVehicleRemoved(removed("bus-1", LINE, OUTSIDE));
        hub.onVehicleRemoved(removed("bus-2", OTHER_LINE, INSIDE));

        await().atMost(Duration.ofSeconds(5)).until(() -> emitter.sent().size() == 1);
        assertThat(emitter.sent().getFirst()).contains("mobilis:bus-1");
    }

    @Test
    void failedSendRemovesSubscription() {
        FakeEmitter emitter = lineSubscription();
        emitter.failWith(new IOException("broken pipe"));
        assertThat(hub.subscriptionCount()).isEqualTo(1);

        hub.onVehicleStateChanged(changed("bus-1", LINE, INSIDE));

        await().atMost(Duration.ofSeconds(5)).until(() -> hub.subscriptionCount() == 0);
    }

    @Test
    void failedPingRemovesSubscription() {
        FakeEmitter emitter = lineSubscription();
        emitter.failWith(new IOException("broken pipe"));

        hub.ping();

        await().atMost(Duration.ofSeconds(5)).until(() -> hub.subscriptionCount() == 0);
    }

    @Test
    void pingSendsSseComment() {
        FakeEmitter emitter = lineSubscription();

        hub.ping();

        await().atMost(Duration.ofSeconds(5)).until(() -> emitter.sent().size() == 1);
        assertThat(emitter.sent().getFirst()).isEqualTo(":ping\n\n");
    }

    @Test
    void completionReleasesSubscriptionOnce() {
        FakeEmitter emitter = lineSubscription();

        emitter.complete();
        emitter.complete();

        assertThat(hub.subscriptionCount()).isZero();
        for (int i = 0; i < 10; i++) {
            hub.subscribeToLine(LINE);
        }
        assertThat(hub.subscriptionCount()).isEqualTo(10);
    }

    @Test
    void listenerReturnsImmediatelyWhenSendBlocks() throws Exception {
        FakeEmitter emitter = lineSubscription();
        CountDownLatch release = emitter.blockSends();

        long startNanos = System.nanoTime();
        hub.onVehicleStateChanged(changed("bus-1", LINE, INSIDE));
        hub.onVehicleRemoved(removed("bus-1", LINE, INSIDE));
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);

        assertThat(elapsedMillis).isLessThan(500);
        assertThat(emitter.sent()).isEmpty();
        release.countDown();
        await().atMost(Duration.ofSeconds(5)).until(() -> emitter.sent().size() == 2);
        assertThat(emitter.sent().get(0)).contains("event:vehicle\n");
        assertThat(emitter.sent().get(1)).contains("event:vehicle-removed\n");
    }

    @Test
    @Timeout(10)
    void slowClientOverflowDoesNotBlockPublisherEvenWhenCompleteBlocks() {
        FakeEmitter emitter = lineSubscription();
        emitter.blockSends();

        long startNanos = System.nanoTime();
        for (int i = 0; i < 1_000; i++) {
            hub.onVehicleStateChanged(changed("bus-" + i, LINE, INSIDE));
        }
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);

        assertThat(elapsedMillis).isLessThan(500);
        assertThat(hub.subscriptionCount()).isZero();
    }

    @Test
    void vehicleLeavingBoxIsRemovedFromClient() {
        FakeEmitter emitter = bboxSubscription();

        hub.onVehicleStateChanged(changed("bus-1", LINE, INSIDE));
        hub.onVehicleStateChanged(changed("bus-1", LINE, OUTSIDE));
        hub.onVehicleStateChanged(changed("bus-1", LINE, OUTSIDE));

        await().atMost(Duration.ofSeconds(5)).until(() -> emitter.sent().size() == 2);
        assertThat(emitter.sent().get(1)).contains("event:vehicle-removed\n").contains("mobilis:bus-1");
    }

    @Test
    void vehicleSwitchingLineIsRemovedFromLineClient() {
        FakeEmitter emitter = lineSubscription();

        hub.onVehicleStateChanged(changed("bus-1", LINE, INSIDE));
        hub.onVehicleStateChanged(changed("bus-1", OTHER_LINE, INSIDE));
        hub.onVehicleStateChanged(changed("never-shown", OTHER_LINE, INSIDE));

        await().atMost(Duration.ofSeconds(5)).until(() -> emitter.sent().size() == 2);
        assertThat(emitter.sent().get(1)).contains("event:vehicle-removed\n").contains("mobilis:bus-1");
    }

    @Test
    void droppedUpdateIsDeliveredOnNextTickAfterWindow() {
        FakeEmitter emitter = lineSubscription();

        hub.onVehicleStateChanged(changed("bus-1", LINE, INSIDE));
        clock.set(START.plusSeconds(2));
        hub.onVehicleStateChanged(changed("bus-1", LINE, new GeoPoint(39.746, -8.806)));
        hub.onVehicleStateChanged(changed("bus-1", LINE, new GeoPoint(39.747, -8.807)));
        clock.set(START.plusSeconds(3));
        hub.ping();
        await().atMost(Duration.ofSeconds(5)).until(() -> emitter.sent().size() == 2);
        assertThat(emitter.sent().get(1)).isEqualTo(":ping\n\n");

        clock.set(START.plusSeconds(6));
        hub.ping();

        await().atMost(Duration.ofSeconds(5)).until(() -> emitter.sent().size() == 4);
        assertThat(emitter.sent().get(2)).contains("event:vehicle\n").contains("39.747");
    }

    @Test
    void updateNotNewerThanTheLastSentIsDropped() {
        FakeEmitter emitter = lineSubscription();
        Instant observed = START.plusSeconds(30);

        hub.onVehicleStateChanged(changedAt("bus-1", INSIDE, observed));
        clock.set(START.plusSeconds(10));
        hub.onVehicleStateChanged(changedAt("bus-1", INSIDE, observed));
        clock.set(START.plusSeconds(20));
        hub.onVehicleStateChanged(changedAt("bus-1", INSIDE, observed.minusSeconds(5)));
        clock.set(START.plusSeconds(30));
        hub.onVehicleStateChanged(changedAt("bus-1", INSIDE, observed.plusSeconds(1)));
        hub.ping();

        awaitPing(emitter);
        assertThat(emitter.sent().stream().filter(e -> e.contains("event:vehicle\n"))).hasSize(2);
    }

    @Test
    void heldUpdateIsNeverReplacedByAnOlderOne() {
        FakeEmitter emitter = lineSubscription();

        hub.onVehicleStateChanged(changedAt("bus-1", INSIDE, START));
        clock.set(START.plusSeconds(2));
        hub.onVehicleStateChanged(changedAt("bus-1", new GeoPoint(39.747, -8.807), START.plusSeconds(2)));
        hub.onVehicleStateChanged(changedAt("bus-1", new GeoPoint(39.746, -8.806), START.plusSeconds(1)));
        clock.set(START.plusSeconds(6));
        hub.ping();

        awaitPing(emitter);
        assertThat(emitter.sent()).hasSize(3);
        assertThat(emitter.sent().get(1)).contains("event:vehicle\n").contains("39.747");
    }

    @Test
    void removalAlwaysPassesAndResetsTheObservationOrder() {
        FakeEmitter emitter = lineSubscription();

        hub.onVehicleStateChanged(changedAt("bus-1", INSIDE, START.plusSeconds(30)));
        hub.onVehicleRemoved(removed("bus-1", LINE, INSIDE));
        hub.onVehicleStateChanged(changedAt("bus-1", INSIDE, START.plusSeconds(10)));
        hub.ping();

        awaitPing(emitter);
        assertThat(emitter.sent().stream().filter(e -> e.contains("event:")).count()).isEqualTo(3);
        assertThat(emitter.sent().get(1)).contains("event:vehicle-removed\n");
    }

    @Test
    void removalDiscardsHeldUpdate() {
        FakeEmitter emitter = lineSubscription();

        hub.onVehicleStateChanged(changed("bus-1", LINE, INSIDE));
        hub.onVehicleStateChanged(changed("bus-1", LINE, INSIDE));
        hub.onVehicleRemoved(removed("bus-1", LINE, INSIDE));
        clock.set(START.plusSeconds(10));
        hub.ping();

        await().atMost(Duration.ofSeconds(5)).until(() -> emitter.sent().size() == 3);
        assertThat(emitter.sent().get(2)).isEqualTo(":ping\n\n");
    }

    @Test
    @Timeout(30)
    void removalCannotOvertakeAFlushInProgress() throws Exception {
        Instant heldObservedAt = START.plusSeconds(1);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch proceed = new CountDownLatch(1);
        // Blocks only while mapping the held update, i.e. inside the subscription monitor during the flush.
        ApiMapper blockingMapper = new ApiMapper() {
            @Override
            Vehicle toVehicle(VehicleState state, Instant now) {
                if (state.observedAt().equals(heldObservedAt)) {
                    entered.countDown();
                    try {
                        proceed.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                return super.toVehicle(state, now);
            }
        };
        VehicleStreamHub raceHub = new VehicleStreamHub(blockingMapper, clock, 10, () -> {
            FakeEmitter emitter = new FakeEmitter();
            emitters.add(emitter);
            return emitter;
        });
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            raceHub.subscribeToLine(LINE);
            FakeEmitter emitter = emitters.getLast();
            raceHub.onVehicleStateChanged(changedAt("bus-1", INSIDE, START));
            await().atMost(Duration.ofSeconds(5)).until(() -> emitter.sent().size() == 1);
            emitter.sent().clear();
            clock.set(START.plusSeconds(1));
            raceHub.onVehicleStateChanged(changedAt("bus-1", INSIDE, heldObservedAt)); // inside the throttle: held

            clock.set(START.plusSeconds(6));
            Future<?> flush = pool.submit(raceHub::ping);
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            AtomicReference<Thread> removalThread = new AtomicReference<>();
            Future<?> removal = pool.submit(() -> {
                removalThread.set(Thread.currentThread());
                raceHub.onVehicleRemoved(removed("bus-1", LINE, INSIDE));
            });
            await().atMost(Duration.ofSeconds(5)).until(() ->
                    removalThread.get() != null && removalThread.get().getState() == Thread.State.BLOCKED);

            proceed.countDown();
            flush.get(5, TimeUnit.SECONDS);
            removal.get(5, TimeUnit.SECONDS);

            await().atMost(Duration.ofSeconds(5)).until(() -> emitter.sent().stream()
                    .filter(e -> e.contains("event:")).count() == 2);
            assertThat(emitter.sent().stream().filter(e -> e.contains("event:"))
                    .map(e -> e.lines().findFirst().orElse("")))
                    .containsExactly("event:vehicle", "event:vehicle-removed");
        } finally {
            pool.shutdownNow();
            raceHub.close();
        }
    }

    @Test
    void closeCompletesOpenSubscriptionsWithoutBlocking() {
        FakeEmitter emitter = lineSubscription();

        hub.close();

        assertThat(hub.subscriptionCount()).isZero();
        assertThat(emitter.completions()).isEqualTo(1);
    }

    @Test
    @Timeout(10)
    void contextClosedCompletesStreamsWithoutBlockingEvenWhenCompleteBlocks() {
        FakeEmitter blocked = lineSubscription();
        blocked.blockSends();
        FakeEmitter open = bboxSubscription();

        long startNanos = System.nanoTime();
        hub.onContextClosed();
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);

        assertThat(elapsedMillis).isLessThan(500);
        assertThat(hub.subscriptionCount()).isZero();
        await().atMost(Duration.ofSeconds(5)).until(() -> open.completions() == 1);
    }

    @Test
    void rejectsSubscriptionsAboveLimit() {
        VehicleStreamHub small = hubWithLimit(2);
        small.subscribeToLine(LINE);
        small.subscribeToBox(BOX);

        assertThatThrownBy(() -> small.subscribeToLine(LINE)).isInstanceOf(StreamCapacityExceededException.class);
        assertThat(small.subscriptionCount()).isEqualTo(2);

        emitters.getFirst().complete();
        small.subscribeToLine(LINE);
        assertThat(small.subscriptionCount()).isEqualTo(2);
        small.close();
    }

    @Test
    void capacityRejectionHappensBeforeEmitterIsCreated() {
        int[] created = {0};
        VehicleStreamHub small = new VehicleStreamHub(new ApiMapper(), clock, 1, () -> {
            created[0]++;
            return new FakeEmitter();
        });
        small.subscribeToLine(LINE);

        assertThatThrownBy(() -> small.subscribeToLine(LINE)).isInstanceOf(StreamCapacityExceededException.class);

        assertThat(created[0]).isEqualTo(1);
        small.close();
    }

    private VehicleStreamHub hubWithLimit(int limit) {
        return new VehicleStreamHub(new ApiMapper(), clock, limit, () -> {
            FakeEmitter emitter = new FakeEmitter();
            emitters.add(emitter);
            return emitter;
        });
    }

    private FakeEmitter lineSubscription() {
        hub.subscribeToLine(LINE);
        return emitters.getLast();
    }

    private FakeEmitter bboxSubscription() {
        hub.subscribeToBox(BOX);
        return emitters.getLast();
    }

    private VehicleStateChanged changed(String vehicleRef, PublicId line, GeoPoint position) {
        return new VehicleStateChanged(new VehicleState("mobilis:" + vehicleRef, "mobilis", line, null, null,
                position, null, clock.instant(), new Confidence(0.8), null, null, null, 1L));
    }

    /** The ping goes through the same FIFO outbox: once it is out, everything queued before it is. */
    private void awaitPing(FakeEmitter emitter) {
        await().atMost(Duration.ofSeconds(5)).until(() -> emitter.sent().stream().anyMatch(e -> e.startsWith(":ping")));
    }

    private VehicleStateChanged changedAt(String vehicleRef, GeoPoint position, Instant observedAt) {
        return new VehicleStateChanged(new VehicleState("mobilis:" + vehicleRef, "mobilis", LINE, null, null,
                position, null, observedAt, new Confidence(0.8), null, null, null, 1L));
    }

    private VehicleRemoved removed(String vehicleRef, PublicId line, GeoPoint lastPosition) {
        return new VehicleRemoved("mobilis:" + vehicleRef, "mobilis", line, lastPosition);
    }

    /** Records what would be written, optionally failing or blocking. */
    private static final class FakeEmitter extends SseEmitter {

        private final List<String> sent = new CopyOnWriteArrayList<>();
        private volatile IOException failure;
        private volatile CountDownLatch gate;

        private final List<Runnable> completionCallbacks = new CopyOnWriteArrayList<>();

        FakeEmitter() {
            super(0L);
        }

        /** An uninitialized emitter never fires callbacks, so the fake plays the container's part. */
        @Override
        public void onCompletion(Runnable callback) {
            completionCallbacks.add(callback);
        }

        private final java.util.concurrent.atomic.AtomicInteger completions =
                new java.util.concurrent.atomic.AtomicInteger();

        int completions() {
            return completions.get();
        }

        /** Shares the blocking gate with send, like the real emitter's write lock. */
        @Override
        public void complete() {
            awaitGate();
            completions.incrementAndGet();
            completionCallbacks.forEach(Runnable::run);
        }

        private void awaitGate() {
            CountDownLatch blocker = gate;
            if (blocker != null) {
                try {
                    blocker.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        List<String> sent() {
            return sent;
        }

        void failWith(IOException failure) {
            this.failure = failure;
        }

        CountDownLatch blockSends() {
            gate = new CountDownLatch(1);
            return gate;
        }

        @Override
        public void send(SseEventBuilder builder) throws IOException {
            CountDownLatch blocker = gate;
            if (blocker != null) {
                try {
                    blocker.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException(e);
                }
            }
            if (failure != null) {
                throw failure;
            }
            StringBuilder text = new StringBuilder();
            builder.build().forEach(part -> text.append(part.getData()));
            sent.add(text.toString());
        }
    }
}
