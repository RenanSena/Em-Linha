package pt.emlinha.shared;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PublicIdTest {

    @Test
    void splitsOnFirstColon() {
        assertEquals(new PublicId("cm", "1503_0:x"), PublicId.parse("cm:1503_0:x"));
    }

    @Test
    void valueJoinsOperatorAndLocalId() {
        assertEquals("cm:1503_0", new PublicId("cm", "1503_0").value());
    }

    @Test
    void rejectsMissingSeparator() {
        assertThrows(IllegalArgumentException.class, () -> PublicId.parse("nocolon"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"cm:", ":x", ":", ""})
    void rejectsBlankParts(String value) {
        var exception = assertThrows(IllegalArgumentException.class, () -> PublicId.parse(value));
        assertEquals("Invalid id format; expected operator:id", exception.getMessage());
    }

    @Test
    void rejectionDoesNotEchoInput() {
        var exception = assertThrows(IllegalArgumentException.class, () -> PublicId.parse("secret-value"));
        assertFalse(exception.getMessage().contains("secret"));
    }
}
