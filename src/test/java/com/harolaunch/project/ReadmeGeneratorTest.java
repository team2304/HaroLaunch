package com.harolaunch.project;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class ReadmeGeneratorTest {
    private final ReadmeGenerator generator = new ReadmeGenerator();
    private final ProjectAnalyzer.Analysis spring = new ProjectAnalyzer.Analysis("Java", "Spring Boot", "Maven", "BACKEND",
            List.of("pom.xml"), true, false, "mvn spring-boot:run");

    @Test
    void includesStackAndRealRunCommand() {
        String readme = generator.generate("Task API", "Tracks tasks.", spring, null, null);
        assertThat(readme).startsWith("# Task API").contains("Tracks tasks.").contains("Spring Boot")
                .contains("```bash\nmvn spring-boot:run\n```");
    }

    @Test
    void includesLiveAndSourceLinksWhenPresent() {
        String readme = generator.generate("Site", "", spring, "https://github.com/dev/site", "https://dev.github.io/site/");
        assertThat(readme).contains("[Live demo](https://dev.github.io/site/)").contains("[Source code](https://github.com/dev/site)");
    }

    @Test
    void omitsLinksSectionWhenNothingIsPublishedYet() {
        assertThat(generator.generate("Site", "", spring, null, null)).doesNotContain("Live demo").doesNotContain("## Links");
    }

    @Test
    void cloneInstructionsUseRepositoryWhenKnown() {
        String readme = generator.generate("Site", "", spring, "https://github.com/dev/site", null);
        assertThat(readme).contains("git clone https://github.com/dev/site.git");
    }
}
