package pt.emlinha.passenger.internal;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.Nullable;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter.SseEventBuilder;
import pt.emlinha.live.VehicleRemoved;
import pt.emlinha.live.VehicleState;
import pt.emlinha.shared.PublicId;

/**
 * One connected client: what it listens to, its per-vehicle throttle and a bounded outbox.
 * <p>
 * Everything the client was sent lives here, so it is released together with the subscription. The outbox is
 * drained by at most one task at a time, so writes to the emitter never interleave and keep their order.
 */
final class Subscription {

    static final Duration THROTTLE = Duration.ofSeconds(5);
    static final int MAX_PENDING_EVENTS = 256;

    private final SseEmitter emitter;
    private final @Nullable PublicId lineId;
    private final @Nullable BoundingBox box;
    /** Vehicle id to the instant it was last sent; also the set of vehicles this client is showing. */
    private final Map<String, Instant> lastSent = new ConcurrentHashMap<>();
    private final BlockingQueue<SseEventBuilder> outbox = new LinkedBlockingQueue<>(MAX_PENDING_EVENTS);
    private final AtomicBoolean draining = new AtomicBoolean();

    private Subscription(SseEmitter emitter, @Nullable PublicId lineId, @Nullable BoundingBox box) {
        this.emitter = emitter;
        this.lineId = lineId;
        this.box = box;
    }

    static Subscription forLine(SseEmitter emitter, PublicId lineId) {
        return new Subscription(emitter, lineId, null);
    }

    static Subscription forBox(SseEmitter emitter, BoundingBox box) {
        return new Subscription(emitter, null, box);
    }

    SseEmitter emitter() {
        return emitter;
    }

    boolean matches(VehicleState state) {
        return lineId != null ? lineId.equals(state.lineId()) : box.contains(state.position());
    }

    /** Line subscriptions match by line; box subscriptions by last position or because the client was sent it. */
    boolean matches(VehicleRemoved removal) {
        if (lineId != null) {
            return lineId.equals(removal.lineId());
        }
        return lastSent.containsKey(removal.vehicleId()) || box.contains(removal.lastPosition());
    }

    /** True when the update is outside the throttle window of this vehicle; records the send time if so. */
    boolean admitUpdate(String vehicleId, Instant now) {
        boolean[] admitted = {false};
        lastSent.compute(vehicleId, (id, previous) -> {
            if (previous == null || !now.isBefore(previous.plus(THROTTLE))) {
                admitted[0] = true;
                return now;
            }
            return previous;
        });
        return admitted[0];
    }

    void forget(String vehicleId) {
        lastSent.remove(vehicleId);
    }

    /** False when the client is too slow: the outbox is full. */
    boolean offer(SseEventBuilder event) {
        return outbox.offer(event);
    }

    boolean tryStartDraining() {
        return draining.compareAndSet(false, true);
    }

    void finishDraining() {
        draining.set(false);
    }

    boolean hasPending() {
        return !outbox.isEmpty();
    }

    @Nullable SseEventBuilder poll() {
        return outbox.poll();
    }

    void send(SseEventBuilder event) throws IOException {
        emitter.send(event);
    }

    void discardPending() {
        outbox.clear();
        lastSent.clear();
    }
}
