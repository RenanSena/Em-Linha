package pt.emlinha.shared;

/** The server is at its concurrent stream limit; the caller may retry later. Carries no caller-visible detail. */
public class StreamCapacityExceededException extends RuntimeException {

    public StreamCapacityExceededException() {
        super("Stream capacity exceeded");
    }
}
