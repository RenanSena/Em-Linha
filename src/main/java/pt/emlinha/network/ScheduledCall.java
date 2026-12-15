package pt.emlinha.network;

import java.time.Instant;
import java.time.LocalDate;
import pt.emlinha.shared.PublicId;

/** A scheduled call of one trip, on one service date, at one stop. */
public record ScheduledCall(PublicId tripId, PublicId lineId, String headsign, LocalDate serviceDate,
                            int stopSequence, Instant scheduledArrival, Instant scheduledDeparture,
                            String lastStopName) {
}
