package com.harolaunch.project;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;
import org.springframework.stereotype.Component;

/** Detects a project's stack from marker files. Paths are relative to the project root. */
@Component
public class ProjectAnalyzer {
    public record Analysis(String language, String framework, String buildTool, String projectType,
                           List<String> detectedFiles, boolean deploymentSupported,
                           Boolean staticSite, String runCommand) {
        /** Projects analysed before these fields existed have them missing in stored JSON. */
        public Analysis {
            staticSite = Boolean.TRUE.equals(staticSite);
            if (runCommand == null) runCommand = "See the project files";
        }
    }

    public Analysis analyze(Set<String> files) {
        Predicate<String> any = suffix -> files.stream().anyMatch(f -> f.equals(suffix) || f.endsWith("/" + suffix));
        Predicate<String> matches = regex -> files.stream().anyMatch(f -> f.toLowerCase(Locale.ROOT).matches(regex));

        boolean maven = any.test("pom.xml");
        boolean gradle = any.test("build.gradle") || any.test("build.gradle.kts");
        boolean android = any.test("AndroidManifest.xml");
        boolean jvm = (maven || gradle) && !android;
        boolean springBoot = jvm && files.stream().anyMatch(f -> f.endsWith("Application.java")
                || f.endsWith("application.yml") || f.endsWith("application.properties"));
        boolean packageJson = any.test("package.json");
        boolean next = matches.test("(.*/)?next\\.config\\.(js|mjs|ts)$");
        boolean angular = any.test("angular.json");
        boolean vue = matches.test("(.*/)?vue\\.config\\.(js|ts)$") || any.test("src/App.vue");
        boolean vite = matches.test("(.*/)?vite\\.config\\.(js|ts|mjs|mts)$");
        boolean react = packageJson && (any.test("src/App.jsx") || any.test("src/App.tsx") || any.test("src/App.js"));
        boolean python = any.test("requirements.txt") || any.test("pyproject.toml");
        boolean django = any.test("manage.py");
        String pythonEntry = any.test("main.py") ? "main.py" : any.test("app.py") ? "app.py" : null;
        boolean rootIndex = files.contains("index.html");
        boolean html = rootIndex || any.test("index.html");
        boolean staticSite = rootIndex && !packageJson && !maven && !gradle && !python;

        String language = android ? "Kotlin/Java (Android)" : jvm ? "Java" : packageJson ? "JavaScript/TypeScript"
                : python || django || pythonEntry != null ? "Python" : html ? "HTML/CSS/JavaScript" : "Unknown";
        String framework = android ? "Android" : springBoot ? "Spring Boot" : jvm ? "Java application"
                : next ? "Next.js" : angular ? "Angular" : vue ? "Vue" : react ? (vite ? "React + Vite" : "React")
                : vite ? "Vite" : django ? "Django" : pythonEntry != null ? "Python web application"
                : python ? "Python project" : html ? "Static website" : "Unknown";
        String build = maven ? "Maven" : gradle ? "Gradle" : packageJson ? "npm" : python ? "pip" : html ? "None" : "Unknown";
        boolean frontend = !android && (next || angular || vue || react || vite || (html && !jvm && !python && !django));
        String type = frontend ? "FRONTEND" : (jvm || django || pythonEntry != null) ? "BACKEND" : "UNKNOWN";
        String run = springBoot ? (maven ? "mvn spring-boot:run" : "./gradlew bootRun")
                : jvm ? (maven ? "mvn package" : "./gradlew build")
                : packageJson ? "npm install && npm run dev"
                : django ? "pip install -r requirements.txt && python manage.py runserver"
                : pythonEntry != null ? "pip install -r requirements.txt && python " + pythonEntry
                : staticSite || html ? "Open index.html in a browser" : "See the project files";
        List<String> detected = files.stream()
                .filter(f -> f.matches("(?i).*(pom\\.xml|build\\.gradle(\\.kts)?|package\\.json|vite\\.config\\..*|next\\.config\\..*|angular\\.json"
                        + "|index\\.html|requirements\\.txt|pyproject\\.toml|manage\\.py|AndroidManifest\\.xml|src/main/java/.*Application\\.java)"))
                .sorted().limit(30).toList();
        boolean supported = !android && (frontend || springBoot);
        return new Analysis(language, framework, build, type, detected, supported, staticSite, run);
    }
}
