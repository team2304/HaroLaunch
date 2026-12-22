package com.harolaunch.project;

import java.util.ArrayList;
import java.util.List;
import com.harolaunch.project.ProjectAnalyzer.Analysis;
import org.springframework.stereotype.Component;

/** Builds a starter README from the detected stack, with real run commands and any known links. Leaves out what is not known. */
@Component
public class ReadmeGenerator {

    public String generate(String name, String description, Analysis analysis, String repositoryUrl, String liveUrl) {
        StringBuilder md = new StringBuilder("# ").append(name).append("\n\n");
        String summary = description == null || description.isBlank() ? sentence(analysis) : description.trim();
        if (!summary.isEmpty()) md.append(summary).append("\n\n");

        boolean hasRepo = repositoryUrl != null && !repositoryUrl.isBlank();
        boolean hasLive = liveUrl != null && !liveUrl.isBlank();
        if (hasRepo || hasLive) {
            md.append("## Links\n\n");
            if (hasLive) md.append("- 🚀 [Live demo](").append(liveUrl).append(")\n");
            if (hasRepo) md.append("- 💻 [Source code](").append(repositoryUrl).append(")\n");
            md.append('\n');
        }

        String rows = row("Language", analysis.language()) + row("Framework", analysis.framework()) + row("Build tool", analysis.buildTool());
        if (!rows.isEmpty()) md.append("## Tech stack\n\n| | |\n|---|---|\n").append(rows).append('\n');

        boolean page = analysis.framework().equals(ProjectAnalyzer.WEBSITE);
        List<String> commands = new ArrayList<>();
        if (hasRepo) commands.addAll(List.of("git clone " + repositoryUrl + ".git", "cd " + repositoryUrl.substring(repositoryUrl.lastIndexOf('/') + 1)));
        // One command per line, because Windows PowerShell does not understand "&&".
        if (!page && !analysis.runCommand().equals(ProjectAnalyzer.NO_COMMAND)) commands.addAll(List.of(analysis.runCommand().split(" && ")));
        if (page || !commands.isEmpty()) md.append("## Getting started\n\n");
        if (!commands.isEmpty()) md.append("```bash\n").append(String.join("\n", commands)).append("\n```\n\n");
        if (page) md.append(analysis.runCommand().replaceFirst("^Open (\\S+)", "Open `$1`")).append(".\n\n");

        return md.append("---\n\nLaunched with [HaroLaunch](https://github.com/team2304/HaroLaunch).\n").toString();
    }

    private static boolean known(String value) { return !value.equals(ProjectAnalyzer.UNKNOWN) && !value.equals("None"); }

    private static String row(String label, String value) { return known(value) ? "| " + label + " | " + value + " |\n" : ""; }

    private static String sentence(Analysis analysis) {
        if (analysis.framework().equals(ProjectAnalyzer.WEBSITE)) return "A static website.";
        String kind = known(analysis.framework()) ? analysis.framework() : analysis.language();
        if (!known(kind)) return "";
        return ("AEIOU".indexOf(kind.charAt(0)) >= 0 ? "An " : "A ") + kind + (kind.matches(".*(application|project)") ? "." : " project.");
    }
}
