package pt.emlinha.ingestion.internal;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Component;

@Component
class IngestionMetrics {

    private final MeterRegistry registry;
    private final ConcurrentHashMap<String, AtomicLong> lastSuccess = new ConcurrentHashMap<>();

    IngestionMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    void accepted(String source, int count) {
        Counter.builder("emlinha.positions.accepted").tag("source", source).register(registry).increment(count);
    }

    void rejected(String source, String reason, int count) {
        if (count > 0) {
            Counter.builder("emlinha.positions.rejected").tag("source", source).tag("reason", reason)
                    .register(registry).increment(count);
        }
    }

    void succeeded(String source, Instant at) {
        lastSuccess.computeIfAbsent(source, this::registerGauge).set(at.getEpochSecond());
    }

    private AtomicLong registerGauge(String source) {
        AtomicLong value = new AtomicLong();
        Gauge.builder("emlinha.source.last_success", value, AtomicLong::get).tag("source", source)
                .register(registry);
        return value;
    }
}
