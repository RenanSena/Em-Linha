package pt.emlinha.shared;

import java.util.Objects;

public record PublicId(String operator, String localId) {

    private static final char SEPARATOR = ':';

    public PublicId {
        Objects.requireNonNull(operator, "operator");
        Objects.requireNonNull(localId, "localId");
    }

    /** Splits on the first separator, so the local id may itself contain colons. Both parts must be non-blank. */
    public static PublicId parse(String value) {
        int separatorIndex = value == null ? -1 : value.indexOf(SEPARATOR);
        if (separatorIndex < 0) {
            throw invalidFormat();
        }
        String operator = value.substring(0, separatorIndex);
        String localId = value.substring(separatorIndex + 1);
        if (operator.isBlank() || localId.isBlank()) {
            throw invalidFormat();
        }
        return new PublicId(operator, localId);
    }

    private static IllegalArgumentException invalidFormat() {
        return new IllegalArgumentException("Invalid id format; expected operator:id");
    }

    public String value() {
        return operator + SEPARATOR + localId;
    }
}
