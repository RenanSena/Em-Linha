package pt.emlinha.live;

import java.time.Instant;
import org.jspecify.annotations.Nullable;
import pt.emlinha.shared.PublicId;

public record LastPassageView(PublicId lineId, Instant passedAt, @Nullable Integer delaySeconds) {
}
