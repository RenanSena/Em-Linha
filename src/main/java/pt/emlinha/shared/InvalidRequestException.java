package pt.emlinha.shared;

/** Caller input that failed validation. The message is caller-safe and is returned in a 400 problem. */
public class InvalidRequestException extends IllegalArgumentException {

    public InvalidRequestException(String message) {
        super(message);
    }
}
