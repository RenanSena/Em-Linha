package pt.emlinha.platform;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.NoSuchElementException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;

// Security filters are disabled: this slice verifies error mapping only; auth is covered elsewhere.
@WebMvcTest(ProblemDetailsAdviceTest.ThrowingController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import({ProblemDetailsAdvice.class, ProblemDetailsAdviceTest.ThrowingController.class})
class ProblemDetailsAdviceTest {

  @Autowired
  private MockMvc mockMvc;

  @Test
  void illegalArgumentBecomesBadRequestWithSafeDetail() throws Exception {
    mockMvc.perform(get("/test/illegal"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.title").isNotEmpty())
        .andExpect(jsonPath("$.status").value(400))
        .andExpect(jsonPath("$.detail").value("bbox span exceeds 0.5 degrees"))
        .andExpect(jsonPath("$.trace").doesNotExist());
  }

  @Test
  void noSuchElementBecomesNotFound() throws Exception {
    mockMvc.perform(get("/test/missing"))
        .andExpect(status().isNotFound())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.title").isNotEmpty())
        .andExpect(jsonPath("$.status").value(404));
  }

  @Test
  void validationErrorBecomesBadRequestWithFieldNames() throws Exception {
    mockMvc.perform(post("/test/validate").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.title").isNotEmpty())
        .andExpect(jsonPath("$.detail").value("Validation failed"))
        .andExpect(jsonPath("$.fields[0]").value("name"));
  }

  @RestController
  static class ThrowingController {

    @GetMapping("/test/illegal")
    String illegal() {
      throw new IllegalArgumentException("bbox span exceeds 0.5 degrees");
    }

    @GetMapping("/test/missing")
    String missing() {
      throw new NoSuchElementException("line x not found");
    }

    @PostMapping("/test/validate")
    String validate(@Valid @RequestBody Body body) {
      return body.name();
    }
  }

  record Body(@NotBlank String name) {
  }
}
