package pt.emlinha.passenger.internal;

import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter.SseEventBuilder;
import org.springframework.http.MediaType;
import pt.emlinha.api.model.VehicleEvent;
import pt.emlinha.live.VehicleRemoved;
import pt.emlinha.live.VehicleStateChanged;
import pt.emlinha.shared.PublicId;
import pt.emlinha.shared.StreamCapacityExceededException;

/**
 * Fans live vehicle events out to connected SSE clients.
 * <p>
 * The event listeners run on the publisher's thread (the live batch thread, the registry sweeper), which must
 * never wait for a client: they only match, throttle and enqueue, and the writes happen on virtual threads.
 */
@Component
class VehicleStreamHub {

    static final Duration EMITTER_TIMEOUT = Duration.ofMinutes(30);
    static final int MAX_SUBSCRIPTIONS = 2_000;
    private static final String VEHICLE_EVENT = "vehicle";
    private static final String VEHICLE_REMOVED_EVENT = "vehicle-removed";
    private static final String PING_COMMENT = "ping";
    private static final Logger log = LoggerFactory.getLogger(VehicleStreamHub.class);

    private final ApiMapper mapper;
    private final Clock clock;
    private final Semaphore permits;
    private final Supplier<SseEmitter> emitterFactory;
    private final Set<Subscription> subscriptions = ConcurrentHashMap.newKeySet();
    private final ExecutorService sender = Executors.newVirtualThreadPerTaskExecutor();

    @Autowired
    VehicleStreamHub(ApiMapper mapper, Clock clock) {
        this(mapper, clock, MAX_SUBSCRIPTIONS, () -> new SseEmitter(EMITTER_TIMEOUT.toMillis()));
    }

    VehicleStreamHub(ApiMapper mapper, Clock clock, int maxSubscriptions, Supplier<SseEmitter> emitterFactory) {
        this.mapper = mapper;
        this.clock = clock;
        this.permits = new Semaphore(maxSubscriptions);
        this.emitterFactory = emitterFactory;
    }

    SseEmitter subscribeToLine(PublicId lineId) {
        return subscribe(emitter -> Subscription.forLine(emitter, lineId));
    }

    SseEmitter subscribeToBox(BoundingBox box) {
        return subscribe(emitter -> Subscription.forBox(emitter, box));
    }

    int subscriptionCount() {
        return subscriptions.size();
    }

    @EventListener
    void onVehicleStateChanged(VehicleStateChanged event) {
        Instant now = clock.instant();
        VehicleEvent[] payload = {null};
        subscriptions.stream()
                .filter(subscription -> subscription.matches(event.state()))
                .filter(subscription -> subscription.admitUpdate(event.state().vehicleId(), now))
                .forEach(subscription -> {
                    if (payload[0] == null) {
                        payload[0] = new VehicleEvent(VehicleEvent.TypeEnum.VEHICLE, event.state().vehicleId())
                                .vehicle(mapper.toVehicle(event.state(), now));
                    }
                    enqueue(subscription, vehicleEvent(VEHICLE_EVENT, payload[0]));
                });
    }

    @EventListener
    void onVehicleRemoved(VehicleRemoved event) {
        VehicleEvent payload = new VehicleEvent(VehicleEvent.TypeEnum.VEHICLE_REMOVED, event.vehicleId());
        for (Subscription subscription : subscriptions) {
            if (subscription.matches(event)) {
                subscription.forget(event.vehicleId());
                enqueue(subscription, vehicleEvent(VEHICLE_REMOVED_EVENT, payload));
            }
        }
    }

    /** Keeps idle connections open through proxies and detects clients that went away. */
    @Scheduled(fixedDelayString = "${emlinha.sse.ping-interval:15s}")
    void ping() {
        for (Subscription subscription : subscriptions) {
            enqueue(subscription, SseEmitter.event().comment(PING_COMMENT));
        }
    }

    @PreDestroy
    void close() {
        sender.shutdownNow();
    }

    private SseEmitter subscribe(java.util.function.Function<SseEmitter, Subscription> factory) {
        if (!permits.tryAcquire()) {
            throw new StreamCapacityExceededException();
        }
        try {
            SseEmitter emitter = emitterFactory.get();
            Subscription subscription = factory.apply(emitter);
            emitter.onCompletion(() -> release(subscription));
            emitter.onError(error -> release(subscription));
            emitter.onTimeout(emitter::complete);
            subscriptions.add(subscription);
            return emitter;
        } catch (RuntimeException e) {
            permits.release();
            throw e;
        }
    }

    private static SseEventBuilder vehicleEvent(String name, VehicleEvent payload) {
        return SseEmitter.event().name(name).data(payload, MediaType.APPLICATION_JSON);
    }

    private void enqueue(Subscription subscription, SseEventBuilder event) {
        if (!subscription.offer(event)) {
            log.warn("Dropping slow SSE client: {} events pending", Subscription.MAX_PENDING_EVENTS);
            terminate(subscription);
            return;
        }
        startDraining(subscription);
    }

    private void startDraining(Subscription subscription) {
        if (subscription.tryStartDraining()) {
            sender.execute(() -> drain(subscription));
        }
    }

    private void drain(Subscription subscription) {
        try {
            do {
                SseEventBuilder next;
                while ((next = subscription.poll()) != null) {
                    subscription.send(next);
                }
                subscription.finishDraining();
            } while (subscription.hasPending() && subscription.tryStartDraining());
        } catch (Exception e) {
            // IOException is a client that went away; anything else is equally fatal for this stream only.
            log.debug("SSE send failed, dropping subscription", e);
            terminate(subscription);
        }
    }

    /** Removes the subscription and closes the stream. Safe to call any number of times. */
    private void terminate(Subscription subscription) {
        release(subscription);
        try {
            subscription.emitter().complete();
        } catch (RuntimeException e) {
            log.debug("SSE emitter already closed", e);
        }
    }

    /** The only place a permit is returned: it is released exactly once per subscription. */
    private void release(Subscription subscription) {
        if (subscriptions.remove(subscription)) {
            permits.release();
            subscription.discardPending();
        }
    }
}
