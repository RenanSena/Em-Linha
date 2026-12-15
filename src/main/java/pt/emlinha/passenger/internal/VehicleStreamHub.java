package pt.emlinha.passenger.internal;

import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter.SseEventBuilder;
import org.springframework.http.MediaType;
import pt.emlinha.api.model.VehicleEvent;
import pt.emlinha.live.VehicleRemoved;
import pt.emlinha.live.VehicleState;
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
    private static final Duration CLOSE_GRACE = Duration.ofSeconds(1);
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
        String vehicleId = event.state().vehicleId();
        Supplier<VehicleEvent> update = memoized(() -> updateEvent(event.state(), now));
        Supplier<VehicleEvent> removal = memoized(() -> removalEvent(vehicleId));
        for (Subscription subscription : subscriptions) {
            if (subscription.matches(event.state())) {
                publish(subscription, () -> subscription.admitUpdate(event.state(), now)
                        ? List.of(vehicleEvent(VEHICLE_EVENT, update.get())) : List.of());
            } else {
                // The vehicle left this client's box or line: tell it, or the marker stays frozen.
                publish(subscription, () -> subscription.forgetIfShown(vehicleId)
                        ? List.of(vehicleEvent(VEHICLE_REMOVED_EVENT, removal.get())) : List.of());
            }
        }
    }

    @EventListener
    void onVehicleRemoved(VehicleRemoved event) {
        Supplier<VehicleEvent> removal = memoized(() -> removalEvent(event.vehicleId()));
        for (Subscription subscription : subscriptions) {
            if (subscription.matches(event)) {
                publish(subscription, () -> {
                    subscription.forget(event.vehicleId());
                    return List.of(vehicleEvent(VEHICLE_REMOVED_EVENT, removal.get()));
                });
            }
        }
    }

    private VehicleEvent updateEvent(VehicleState state, Instant now) {
        return new VehicleEvent(VehicleEvent.TypeEnum.VEHICLE, state.vehicleId())
                .vehicle(mapper.toVehicle(state, now));
    }

    private static VehicleEvent removalEvent(String vehicleId) {
        return new VehicleEvent(VehicleEvent.TypeEnum.VEHICLE_REMOVED, vehicleId);
    }

    private static <T> Supplier<T> memoized(Supplier<T> source) {
        Object[] holder = {null};
        return () -> {
            if (holder[0] == null) {
                holder[0] = source.get();
            }
            @SuppressWarnings("unchecked")
            T value = (T) holder[0];
            return value;
        };
    }

    /**
     * Keeps idle connections open through proxies, detects clients that went away and delivers the latest
     * update the throttle held back once its window has expired.
     */
    @Scheduled(fixedDelayString = "${emlinha.sse.ping-interval:15s}")
    void ping() {
        Instant now = clock.instant();
        for (Subscription subscription : subscriptions) {
            publish(subscription, () -> {
                List<SseEventBuilder> events = new ArrayList<>();
                for (VehicleState held : subscription.takeExpired(now)) {
                    events.add(vehicleEvent(VEHICLE_EVENT, updateEvent(held, now)));
                }
                events.add(SseEmitter.event().comment(PING_COMMENT));
                return events;
            });
        }
    }

    /**
     * Graceful shutdown waits for in-flight requests, and an SSE stream lasts up to {@link #EMITTER_TIMEOUT}. The
     * context-closed event comes before the web server's graceful phase, so the streams are completed here (on the
     * sender threads, never blocking the closing thread) and the shutdown is not held by them.
     */
    @EventListener(ContextClosedEvent.class)
    void onContextClosed() {
        completeAll();
    }

    @PreDestroy
    void close() {
        completeAll();
        sender.shutdown();
        try {
            if (!sender.awaitTermination(CLOSE_GRACE.toMillis(), TimeUnit.MILLISECONDS)) {
                sender.shutdownNow();
            }
        } catch (InterruptedException e) {
            sender.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    private void completeAll() {
        for (Subscription subscription : subscriptions) {
            release(subscription);
            completeAsync(subscription);
        }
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

    /**
     * Decides what to send and queues it as one step. The decision (throttle, forget, flush) and the offer share
     * the subscription's monitor, so a removal can never be overtaken by an older update. The monitor is safe on
     * the publisher and scheduler threads: inside it there is only map work and a non-blocking {@code offer},
     * and an overflow is handled after it is released (permit freed, {@code complete()} on the executor). The
     * monitor is never held while sending.
     */
    private void publish(Subscription subscription, Supplier<List<SseEventBuilder>> decide) {
        boolean offeredAny = false;
        boolean overflow = false;
        synchronized (subscription) {
            for (SseEventBuilder event : decide.get()) {
                if (!subscription.offer(event)) {
                    overflow = true;
                    break;
                }
                offeredAny = true;
            }
        }
        if (overflow) {
            log.warn("Dropping slow SSE client: {} events pending", Subscription.MAX_PENDING_EVENTS);
            // complete() shares a lock with the blocked send, so it must not run on the publisher's thread.
            release(subscription);
            completeAsync(subscription);
        } else if (offeredAny) {
            startDraining(subscription);
        }
    }

    private void startDraining(Subscription subscription) {
        if (!subscription.tryStartDraining()) {
            return;
        }
        try {
            sender.execute(() -> drain(subscription));
        } catch (RejectedExecutionException e) {
            // Shutting down: drop the subscription here; complete() could block the caller.
            release(subscription);
            subscription.finishDraining();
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

    /** Runs on a sender thread only: removes the subscription and closes the stream. */
    private void terminate(Subscription subscription) {
        release(subscription);
        completeQuietly(subscription);
    }

    private void completeAsync(Subscription subscription) {
        try {
            sender.execute(() -> completeQuietly(subscription));
        } catch (RejectedExecutionException e) {
            log.debug("SSE executor closed; leaving the emitter to the container");
        }
    }

    private void completeQuietly(Subscription subscription) {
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
