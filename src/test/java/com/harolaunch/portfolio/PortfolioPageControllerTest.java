package com.harolaunch.portfolio;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class PortfolioPageControllerTest {
    @Test
    void shortProfileLinkServesPortfolioPage() throws Exception {
        MockMvcBuilders.standaloneSetup(new PortfolioPageController()).build()
                .perform(get("/u/jane-doe-1a2b3c4d"))
                .andExpect(status().isOk())
                .andExpect(forwardedUrl("/portfolio.html"));
    }
}
