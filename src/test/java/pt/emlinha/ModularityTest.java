package pt.emlinha;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

class ModularityTest {

    @Test
    void modulesRespectBoundaries() {
        ApplicationModules.of(EmLinhaApplication.class).verify();
    }
}
