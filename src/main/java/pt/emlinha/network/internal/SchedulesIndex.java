package pt.emlinha.network.internal;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Service;
import pt.emlinha.network.Journey;
import pt.emlinha.network.NetworkVersionActivated;
import pt.emlinha.network.ScheduledCall;
import pt.emlinha.network.Schedules;
import pt.emlinha.network.TripPlan;
import pt.emlinha.shared.PublicId;

/**
 * Keeps one immutable {@link Timetable} and its {@link NetworkViews} per operator, built at startup and rebuilt
 * after each activation of a new network version. Readers never block: a rebuild swaps the operator's entry
 * atomically, so schedules and catalog always describe the same version.
 */
@Service
class SchedulesIndex implements Schedules {

    private static final Logger log = LoggerFactory.getLogger(SchedulesIndex.class);
    private static final ZoneId DEFAULT_ZONE = ZoneId.of("Europe/Lisbon");

    /** The version id orders concurrent rebuilds: an older version never replaces a newer one. */
    private record Entry(long feedVersionId, Timetable timetable, NetworkViews views) {
    }

    private final ActiveFeedRepository feeds;
    private final boolean devCalendarShift;
    private final Map<String, Entry> timetables = new ConcurrentHashMap<>();

    SchedulesIndex(ActiveFeedRepository feeds,
                   @Value("${emlinha.network.dev-calendar-shift:false}") boolean devCalendarShift) {
        this.feeds = feeds;
        this.devCalendarShift = devCalendarShift;
    }

    @EventListener(ApplicationReadyEvent.class)
    void buildAll() {
        for (String operatorSlug : feeds.operatorsWithActiveVersion()) {
            try {
                rebuild(operatorSlug);
            } catch (RuntimeException e) {
                log.warn("Could not build schedules of operator {}: {}", operatorSlug, e.toString(), e);
            }
        }
    }

    @ApplicationModuleListener
    void on(NetworkVersionActivated event) {
        rebuild(event.operatorSlug());
    }

    void rebuild(String operatorSlug) {
        feeds.load(operatorSlug).ifPresentOrElse(active -> {
            Entry built = new Entry(active.feedVersionId(),
                    new Timetable(operatorSlug, active.feed(), devCalendarShift),
                    NetworkViewsBuilder.build(operatorSlug, active.operatorName(), active.operatorKind(),
                            active.feed()));
            timetables.merge(operatorSlug, built,
                    (current, candidate) -> candidate.feedVersionId() >= current.feedVersionId() ? candidate : current);
            log.info("Schedules of operator {} built from feed version {}", operatorSlug, active.feedVersionId());
        }, () -> timetables.remove(operatorSlug));
    }

    /** Feed version the operator's current entry was built from. */
    OptionalLong builtVersion(String operatorSlug) {
        Entry entry = timetables.get(operatorSlug);
        return entry == null ? OptionalLong.empty() : OptionalLong.of(entry.feedVersionId());
    }

    Optional<NetworkViews> views(String operatorSlug) {
        return Optional.ofNullable(timetables.get(operatorSlug)).map(Entry::views);
    }

    /** Views of every operator with a built network, ordered by operator slug. */
    List<NetworkViews> allViews() {
        return timetables.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .map(entry -> entry.getValue().views()).toList();
    }

    @Override
    public Optional<TripPlan> trip(String operatorSlug, String tripGtfsId) {
        return timetable(operatorSlug).flatMap(timetable -> timetable.trip(tripGtfsId));
    }

    @Override
    public Optional<LocalDate> resolveServiceDate(String operatorSlug, String tripGtfsId, Instant observedAt) {
        return timetable(operatorSlug).flatMap(timetable -> timetable.resolveServiceDate(tripGtfsId, observedAt));
    }

    /** An operator without schedules falls back to the default feed time zone, Europe/Lisbon. */
    @Override
    public Instant toInstant(String operatorSlug, LocalDate serviceDate, int secondsSinceServiceMidnight) {
        return timetable(operatorSlug)
                .map(timetable -> timetable.toInstant(serviceDate, secondsSinceServiceMidnight))
                .orElseGet(() -> Timetable.toInstant(DEFAULT_ZONE, serviceDate, secondsSinceServiceMidnight));
    }

    @Override
    public List<ScheduledCall> callsAt(PublicId stopId, Instant from, Instant to) {
        return listFor(stopId.operator(), timetable -> timetable.callsAt(stopId.localId(), from, to));
    }

    @Override
    public List<Journey> journeys(PublicId from, @Nullable PublicId to, Instant now) {
        if (to != null && !to.operator().equals(from.operator())) {
            return List.of();
        }
        return listFor(from.operator(),
                timetable -> timetable.journeys(from.localId(), to == null ? null : to.localId(), now));
    }

    private Optional<Timetable> timetable(String operatorSlug) {
        return Optional.ofNullable(timetables.get(operatorSlug)).map(Entry::timetable);
    }

    private <T> List<T> listFor(String operatorSlug, Function<Timetable, List<T>> query) {
        return timetable(operatorSlug).map(query).orElse(List.of());
    }
}
