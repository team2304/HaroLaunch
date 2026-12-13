package com.harolaunch.project;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.Test;

class ProjectAnalyzerTest {
    private final ProjectAnalyzer analyzer = new ProjectAnalyzer();

    @Test
    void detectsPlainStaticSite() {
        var analysis = analyzer.analyze(Set.of("index.html", "css/style.css", "js/app.js"));
        assertThat(analysis.framework()).isEqualTo("Static website");
        assertThat(analysis.staticSite()).isTrue();
        assertThat(analysis.runCommand()).contains("index.html");
    }

    @Test
    void reactViteIsNotStatic() {
        var analysis = analyzer.analyze(Set.of("package.json", "vite.config.ts", "index.html", "src/App.tsx"));
        assertThat(analysis.framework()).isEqualTo("React + Vite");
        assertThat(analysis.staticSite()).isFalse();
        assertThat(analysis.runCommand()).isEqualTo("npm install && npm run dev");
    }

    @Test
    void detectsSpringBoot() {
        var analysis = analyzer.analyze(Set.of("pom.xml", "src/main/java/com/x/DemoApplication.java", "src/main/resources/application.yml"));
        assertThat(analysis.framework()).isEqualTo("Spring Boot");
        assertThat(analysis.buildTool()).isEqualTo("Maven");
        assertThat(analysis.runCommand()).isEqualTo("mvn spring-boot:run");
    }

    @Test
    void detectsNextJs() {
        var analysis = analyzer.analyze(Set.of("package.json", "next.config.mjs", "app/page.tsx"));
        assertThat(analysis.framework()).isEqualTo("Next.js");
        assertThat(analysis.projectType()).isEqualTo("FRONTEND");
    }

    @Test
    void detectsVueAndAngular() {
        assertThat(analyzer.analyze(Set.of("package.json", "src/App.vue")).framework()).isEqualTo("Vue");
        assertThat(analyzer.analyze(Set.of("package.json", "angular.json")).framework()).isEqualTo("Angular");
    }

    @Test
    void detectsDjangoAndFastApi() {
        assertThat(analyzer.analyze(Set.of("manage.py", "requirements.txt")).framework()).isEqualTo("Django");
        var api = analyzer.analyze(Set.of("main.py", "requirements.txt"));
        assertThat(api.framework()).isEqualTo("Python web application");
        assertThat(api.runCommand()).isEqualTo("pip install -r requirements.txt && python main.py");
    }

    @Test
    void androidIsNotSpringBoot() {
        var analysis = analyzer.analyze(Set.of("build.gradle", "app/src/main/AndroidManifest.xml", "app/src/main/res/values/strings.xml"));
        assertThat(analysis.framework()).isEqualTo("Android");
        assertThat(analysis.deploymentSupported()).isFalse();
    }

    @Test
    void analysisSavedBeforeNewFieldsStillLoads() {
        String legacy = "{\"language\":\"Java\",\"framework\":\"Spring Boot\",\"buildTool\":\"Maven\",\"projectType\":\"BACKEND\","
                + "\"detectedFiles\":[\"pom.xml\"],\"deploymentSupported\":true}";
        var analysis = tools.jackson.databind.json.JsonMapper.builder().build().readValue(legacy, ProjectAnalyzer.Analysis.class);
        assertThat(analysis.staticSite()).isFalse();
        assertThat(analysis.framework()).isEqualTo("Spring Boot");
    }
}
