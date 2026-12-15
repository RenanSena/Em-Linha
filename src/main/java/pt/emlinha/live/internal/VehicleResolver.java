package pt.emlinha.live.internal;

import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Maps a source's vehicle reference to the {@code vehicle} row, creating it and its {@code vehicle_source_ref} on
 * first sight. Each lookup or creation commits on its own, so a cached id always refers to a committed row.
 */
@Component
class VehicleResolver {

    private record SourceRef(long sourceId, String vehicleRef) {
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate ownTransaction;
    private final Map<SourceRef, Long> cache = new ConcurrentHashMap<>();

    VehicleResolver(JdbcClient jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.ownTransaction = new TransactionTemplate(transactionManager);
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Empty when the operator does not exist. */
    OptionalLong resolve(long sourceId, String operatorSlug, String vehicleRef) {
        Long vehicleId = cache.computeIfAbsent(new SourceRef(sourceId, vehicleRef),
                ref -> findOrCreate(ref, operatorSlug));
        return vehicleId == null ? OptionalLong.empty() : OptionalLong.of(vehicleId);
    }

    private @Nullable Long findOrCreate(SourceRef ref, String operatorSlug) {
        Optional<Long> created = ownTransaction.execute(status -> {
            Optional<Long> existing = find(ref);
            if (existing.isPresent()) {
                return existing;
            }
            Optional<Long> vehicleId = insertVehicle(operatorSlug, ref.vehicleRef());
            if (vehicleId.isPresent() && !insertSourceRef(vehicleId.get(), ref)) {
                // Another writer linked this reference first: undo our vehicle and use theirs.
                status.setRollbackOnly();
                return Optional.empty();
            }
            return vehicleId;
        });
        if (created != null && created.isPresent()) {
            return created.get();
        }
        return ownTransaction.execute(status -> find(ref)).orElse(null);
    }

    private Optional<Long> find(SourceRef ref) {
        return jdbc.sql("select vehicle_id from vehicle_source_ref where source_id = :source and external_ref = :ref")
                .param("source", ref.sourceId()).param("ref", ref.vehicleRef())
                .query(Long.class).optional();
    }

    private Optional<Long> insertVehicle(String operatorSlug, String vehicleRef) {
        return jdbc.sql("""
                        insert into vehicle (operator_id, label)
                        select id, :label from operator where slug = :operator
                        returning id
                        """)
                .param("label", vehicleRef).param("operator", operatorSlug)
                .query(Long.class).optional();
    }

    private boolean insertSourceRef(long vehicleId, SourceRef ref) {
        return jdbc.sql("""
                        insert into vehicle_source_ref (vehicle_id, source_id, external_ref)
                        values (:vehicle, :source, :ref)
                        on conflict (source_id, external_ref) do nothing
                        """)
                .param("vehicle", vehicleId).param("source", ref.sourceId()).param("ref", ref.vehicleRef())
                .update() == 1;
    }
}
