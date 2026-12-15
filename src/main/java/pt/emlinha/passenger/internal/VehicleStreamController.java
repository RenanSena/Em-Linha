package pt.emlinha.passenger.internal;

import java.util.NoSuchElementException;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import pt.emlinha.network.NetworkCatalog;
import pt.emlinha.shared.PublicId;

/** Server-Sent Events for live vehicles. Hand-written: the {@code streams} tag is excluded from generation. */
@RestController
class VehicleStreamController {

    private final NetworkCatalog catalog;
    private final VehicleStreamHub hub;

    VehicleStreamController(NetworkCatalog catalog, VehicleStreamHub hub) {
        this.catalog = catalog;
        this.hub = hub;
    }

    @GetMapping(path = "/api/v1/lines/{lineId}/vehicles/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter streamLineVehicles(@PathVariable String lineId) {
        PublicId id = PublicId.parse(lineId);
        catalog.line(id).orElseThrow(() -> new NoSuchElementException("Unknown line"));
        return hub.subscribeToLine(id);
    }

    @GetMapping(path = "/api/v1/vehicles/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter streamVehicles(@RequestParam String bbox) {
        return hub.subscribeToBox(BoundingBox.parse(bbox));
    }
}
