package pt.emlinha.live.internal;

import java.util.List;
import pt.emlinha.live.StopPassageDetected;
import pt.emlinha.live.VehicleState;

public record TrackingResult(TrackedVehicle next, VehicleState state, List<StopPassageDetected> passages) {
}
