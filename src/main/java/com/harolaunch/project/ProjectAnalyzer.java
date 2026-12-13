package com.harolaunch.project;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class ProjectAnalyzer {
    public record Analysis(String language, String framework, String buildTool, String projectType,
                           List<String> detectedFiles, boolean deploymentSupported) {}

    public Analysis analyze(Set<String> files) {
        boolean spring = files.stream().anyMatch(f -> f.endsWith("pom.xml") || f.endsWith("build.gradle") || f.endsWith("build.gradle.kts"));
        boolean springBoot = files.stream().anyMatch(f -> f.endsWith("pom.xml") || f.endsWith("build.gradle") || f.endsWith("build.gradle.kts"))
                && files.stream().anyMatch(f -> f.endsWith("Application.java") || f.endsWith("application.yml") || f.endsWith("application.properties"));
        boolean packageJson = files.stream().anyMatch(f -> f.equals("package.json") || f.endsWith("/package.json"));
        boolean vite = files.stream().anyMatch(f -> f.toLowerCase(Locale.ROOT).matches(".*vite\\.config\\.(js|ts|mjs|mts)$"));
        boolean react = packageJson && files.stream().anyMatch(f -> f.endsWith("src/App.jsx") || f.endsWith("src/App.tsx"));
        boolean python = files.stream().anyMatch(f -> f.endsWith("requirements.txt") || f.endsWith("pyproject.toml"));
        boolean pythonWeb = files.stream().anyMatch(f -> f.endsWith("manage.py") || f.endsWith("main.py") || f.endsWith("app.py"));
        boolean html = files.stream().anyMatch(f -> f.equals("index.html") || f.endsWith("/index.html"));
        String language = spring ? "Java" : packageJson ? "JavaScript/TypeScript" : python ? "Python" : html ? "HTML/CSS/JavaScript" : "Unknown";
        String framework = springBoot ? "Spring Boot" : react ? (vite ? "React + Vite" : "React") : vite ? "Vite" : pythonWeb ? "Python web application" : python ? "Python project" : html ? "Static website" : "Unknown";
        String build = files.contains("pom.xml") || files.stream().anyMatch(f -> f.endsWith("/pom.xml")) ? "Maven"
                : files.stream().anyMatch(f -> f.endsWith("build.gradle") || f.endsWith("build.gradle.kts")) ? "Gradle"
                : packageJson ? "npm" : python ? "pip" : html ? "None" : "Unknown";
        String type = html || react || vite ? "FRONTEND" : spring || pythonWeb ? "BACKEND" : "UNKNOWN";
        return new Analysis(language, framework, build, type,
                files.stream().filter(f -> f.matches("(?i).*(pom\\.xml|build\\.gradle(\\.kts)?|package\\.json|vite\\.config\\..*|index\\.html|src/main/java/.*Application\\.java)"))
                        .sorted().limit(30).toList(), html || react || vite || springBoot);
    }
}
