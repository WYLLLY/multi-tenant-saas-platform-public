package com.acme.saas;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.acme.saas.platform.web.ApiExceptionHandler;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.web.bind.annotation.*;

class ErrorContractTest {
  @RestController
  static class FixtureController {
    record Input(@NotBlank String name) {}

    @PostMapping("/fixture")
    Input validate(@Valid @RequestBody Input input) {
      return input;
    }

    @GetMapping("/failure")
    String fail() {
      throw new IllegalStateException("private-database-detail");
    }
  }

  @Test
  void invalidFieldsHaveStableProblemContract() throws Exception {
    var validator = new LocalValidatorFactoryBean();
    validator.afterPropertiesSet();
    try {
      var mvc =
          MockMvcBuilders.standaloneSetup(new FixtureController())
              .setControllerAdvice(new ApiExceptionHandler())
              .setValidator(validator)
              .build();
      mvc.perform(
              post("/fixture").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"\"}"))
          .andExpect(status().isBadRequest())
          .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
          .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
          .andExpect(jsonPath("$.errors.name").exists());
    } finally {
      validator.close();
    }
  }

  @Test
  void unexpectedErrorsDoNotExposeInternalDetails() throws Exception {
    var mvc =
        MockMvcBuilders.standaloneSetup(new FixtureController())
            .setControllerAdvice(new ApiExceptionHandler())
            .build();
    mvc.perform(get("/failure"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
        .andExpect(
            content()
                .string(
                    org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("private-database-detail"))));
  }
}
