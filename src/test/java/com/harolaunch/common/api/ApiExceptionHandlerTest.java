package com.harolaunch.common.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

class ApiExceptionHandlerTest {

    @RestController
    static class ThrowingController {
        @GetMapping("/missing") void missing() { throw new NotFoundException("Project was not found."); }
        @GetMapping("/bad") void bad() { throw new IllegalArgumentException("Bad input."); }
        @GetMapping("/upstream") void upstream() { throw new UpstreamException(422, "GitHub returned 422: name already exists"); }
        @GetMapping("/broken") void broken() { throw new IllegalStateException("db password leaked in message"); }
    }

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new ThrowingController())
            .setControllerAdvice(new ApiExceptionHandler()).build();

    @Test
    void notFoundBecomes404() throws Exception {
        mvc.perform(get("/missing")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Project was not found."));
    }

    @Test
    void illegalArgumentBecomes400() throws Exception {
        mvc.perform(get("/bad")).andExpect(status().isBadRequest());
    }

    @Test
    void upstreamFailureBecomes502WithMessage() throws Exception {
        mvc.perform(get("/upstream")).andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.detail").value("GitHub returned 422: name already exists"));
    }

    @Test
    void unexpectedStateBecomes500WithoutLeakingDetail() throws Exception {
        mvc.perform(get("/broken")).andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.detail").value("Unexpected server error."));
    }
}
