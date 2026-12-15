package pt.emlinha.live;

import java.time.Instant;
import org.jspecify.annotations.Nullable;
import pt.emlinha.network.ScheduledCall;

/** {@code live} is true when {@code expectedAt} comes from an estimate or a tracked vehicle, not the timetable. */
public record ArrivalView(ScheduledCall call, Instant expectedAt, boolean live, @Nullable Integer delaySeconds,
                          @Nullable Long dataAgeSeconds) {
}
