package pt.emlinha.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.web.servlet.MockMvc;
import pt.emlinha.PostgisTestcontainer;

@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgisTestcontainer.class)
class SecurityConfigIT {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectProvider<UserDetailsService> userDetailsService;

    @Test
    void contextStartsWithoutJwtIssuerAndHasNoDefaultUser() {
        assertThat(userDetailsService.getIfAvailable()).isNull();
    }

    @Test
    void healthAndPrometheusArePublic() throws Exception {
        mockMvc.perform(get("/actuator/health")).andExpect(status().is2xxSuccessful());
        int prometheus = mockMvc.perform(get("/actuator/prometheus")).andReturn().getResponse().getStatus();
        assertThat(prometheus).isNotIn(401, 403);
    }

    @Test
    void otherActuatorEndpointsAreDenied() throws Exception {
        mockMvc.perform(get("/actuator/env")).andExpect(status().isUnauthorized());
    }

    @Test
    void writesOutsideIngestAreRejected() throws Exception {
        mockMvc.perform(post("/api/v1/operators")).andExpect(status().isUnauthorized());
    }

    @Test
    void operatorPathsAreDeniedWhileJwtChainIsInactive() throws Exception {
        int status = mockMvc.perform(get("/api/v1/operator/x")).andReturn().getResponse().getStatus();
        assertThat(status).isIn(401, 403);
    }
}
