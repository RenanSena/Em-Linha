package pt.emlinha.live;

import org.jspecify.annotations.Nullable;
import pt.emlinha.shared.GeoPoint;
import pt.emlinha.shared.PublicId;

public record VehicleRemoved(String vehicleId, String operatorSlug, @Nullable PublicId lineId,
                             GeoPoint lastPosition) {
}
