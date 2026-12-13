package com.harolaunch.portfolio;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

/** Serves shareable portfolio links like /u/jane-doe-1a2b3c4d. The page loads its data from the public API. */
@Controller
public class PortfolioPageController {
    @GetMapping("/u/{slug}")
    public String portfolio(@PathVariable String slug) {
        return "forward:/portfolio.html";
    }
}
