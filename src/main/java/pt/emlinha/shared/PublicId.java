package pt.emlinha.shared;

import java.util.Objects;

public record PublicId(String operator, String localId) {

    private static final char SEPARATOR = ':';

    public PublicId {
        Objects.requireNonNull(operator, "operator");
        Objects.requireNonNull(localId, "localId");
    }

    /** Splits on the first separator, so the local id may itself contain colons. */
    public static PublicId parse(String value) {
        int separatorIndex = value == null ? -1 : value.indexOf(SEPARATOR);
        if (separatorIndex < 0) {
            throw new IllegalArgumentException("Public id must be '<operator>:<localId>': " + value);
        }
        return new PublicId(value.substring(0, separatorIndex), value.substring(separatorIndex + 1));
    }

    public String value() {
        return operator + SEPARATOR + localId;
    }
}
