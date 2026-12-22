package com.harolaunch.project;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import com.harolaunch.project.ProjectAnalyzer.Analysis;
import org.junit.jupiter.api.Test;

class ReadmeGeneratorTest {
    private final ReadmeGenerator generator = new ReadmeGenerator();
    private final Analysis spring = stack("Java", "Spring Boot", "Maven", "mvn spring-boot:run");

    private static Analysis stack(String language, String framework, String buildTool, String runCommand) {
        return new Analysis(language, framework, buildTool, "UNKNOWN", List.of(), false, framework.equals("Static website"), runCommand, "", null, null, null);
    }

    @Test
    void includesStackAndRealRunCommand() {
        String readme = generator.generate("Task API", "Tracks tasks.", spring, null, null);
        assertThat(readme).startsWith("# Task API").contains("Tracks tasks.").contains("| Framework | Spring Boot |")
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
    void cloneInstructionsEnterTheRepositoryFolder() {
        String readme = generator.generate("Site", "", spring, "https://github.com/dev/site", null);
        assertThat(readme).contains("```bash\ngit clone https://github.com/dev/site.git\ncd site\nmvn spring-boot:run\n```");
    }

    @Test
    void openingAPageIsNotAShellCommand() {
        String readme = generator.generate("Site", "", stack("HTML/CSS/JavaScript", "Static website", "None", "Open index.html in a browser"), null, null);
        assertThat(readme).contains("Open `index.html` in a browser.").doesNotContain("```").doesNotContain("Build tool");
    }

    @Test
    void leavesOutWhatIsNotKnown() {
        String readme = generator.generate("Notes", "", stack("Unknown", "Unknown", "Unknown", "See the project files"), null, null);
        assertThat(readme).doesNotContain("Unknown").doesNotContain("Tech stack").doesNotContain("Getting started").doesNotContain("```");
    }

    @Test
    void firstSentenceIsGrammatical() {
        assertThat(generator.generate("App", "", stack("TypeScript", "Angular", "npm", "npm start"), null, null)).contains("\nAn Angular project.\n");
        assertThat(generator.generate("Site", "", stack("HTML/CSS/JavaScript", "Static website", "None", "Open index.html in a browser"), null, null))
                .contains("\nA static website.\n");
        assertThat(generator.generate("Game", "", stack("Python", "Python application", "None", "python main.py"), null, null)).contains("\nA Python application.\n");
        assertThat(generator.generate("Tool", "", stack("Go", "Unknown", "Unknown", "See the project files"), null, null)).contains("\nA Go project.\n");
    }
}
