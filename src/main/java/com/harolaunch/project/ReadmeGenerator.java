package com.harolaunch.project;

import org.springframework.stereotype.Component;

/** Builds a starter README from the detected stack, with real run commands and any known links. */
@Component
public class ReadmeGenerator {

    public String generate(String name, String description, ProjectAnalyzer.Analysis analysis, String repositoryUrl, String liveUrl) {
        StringBuilder md = new StringBuilder("# ").append(name).append("\n\n");
        md.append(description == null || description.isBlank() ? "A " + analysis.framework() + " project." : description.trim()).append("\n\n");

        boolean hasRepo = repositoryUrl != null && !repositoryUrl.isBlank();
        boolean hasLive = liveUrl != null && !liveUrl.isBlank();
        if (hasRepo || hasLive) {
            md.append("## Links\n\n");
            if (hasLive) md.append("- 🚀 [Live demo](").append(liveUrl).append(")\n");
            if (hasRepo) md.append("- 💻 [Source code](").append(repositoryUrl).append(")\n");
            md.append('\n');
        }

        md.append("## Tech stack\n\n| | |\n|---|---|\n")
                .append("| Language | ").append(analysis.language()).append(" |\n")
                .append("| Framework | ").append(analysis.framework()).append(" |\n")
                .append("| Build tool | ").append(analysis.buildTool()).append(" |\n\n");

        md.append("## Getting started\n\n```bash\n");
        if (hasRepo) md.append("git clone ").append(repositoryUrl).append(".git\n");
        md.append("```\n\n");
        md.append("Run it locally:\n\n```bash\n").append(analysis.runCommand() == null ? "See the project files" : analysis.runCommand()).append("\n```\n\n");

        md.append("---\n\nLaunched with [HaroLaunch](https://github.com/team2304/HaroLaunch).\n");
        return md.toString().replace("```bash\n```\n\n", "");
    }
}
