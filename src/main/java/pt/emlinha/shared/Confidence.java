package pt.emlinha.shared;

public record Confidence(double value) {

    public Confidence {
        if (!(value >= 0 && value <= 1)) {
            throw new IllegalArgumentException("Confidence must be within [0, 1]: " + value);
        }
    }

    public Confidence times(double factor) {
        return new Confidence(value * factor);
    }
}
