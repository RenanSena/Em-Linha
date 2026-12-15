package pt.emlinha.network;

import java.time.Instant;
import pt.emlinha.shared.PublicId;

/**
 * A direct ride between two stops. Built from the schedule only, so {@code live} and {@code arrivalLive} are
 * false and {@code delayMinutes} is 0 until a real-time source feeds them.
 */
public record Journey(PublicId lineId, String name, int routeType, String destination, Instant departure,
                      Instant arrival, boolean live, boolean arrivalLive, long delayMinutes) {
}
