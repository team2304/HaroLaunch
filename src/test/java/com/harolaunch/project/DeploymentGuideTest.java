package com.harolaunch.project;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import com.harolaunch.project.ProjectAnalyzer.Analysis;
import org.junit.jupiter.api.Test;

class DeploymentGuideTest {
    private static final String REPO = "https://github.com/dev/app";

    private static Analysis frontend(String framework, String directory, String buildCommand, String output) {
        return new Analysis("JavaScript", framework, "npm", "FRONTEND", List.of(), true, false, "npm install && npm run dev", directory, buildCommand, output, null);
    }

    private static Analysis spring(String buildTool, String directory, String javaVersion, String... files) {
        return new Analysis("Java", "Spring Boot", buildTool, "BACKEND", List.of(files), true, false, "", directory,
                buildTool.equals("Maven") ? "mvn -DskipTests package" : "./gradlew bootJar", null, javaVersion);
    }

    @Test
    void staticSiteIsServedAsItIs() {
        var guide = DeploymentGuide.of(new Analysis("HTML/CSS/JavaScript", "Static website", "None", "FRONTEND", List.of("index.html"), true, true, "", "", null, null, null), REPO);
        assertThat(guide.instructions()).contains("GitHub Pages");
        assertThat(guide.configFiles()).containsOnlyKeys(".nojekyll");
        assertThat(guide.configFiles().get(".nojekyll")).isNotEmpty();
    }

    @Test
    void jekyllSiteStillRunsJekyll() {
        var guide = DeploymentGuide.of(new Analysis("HTML/CSS/JavaScript", "Static website", "None", "FRONTEND", List.of("index.html", "_config.yml"), true, true, "", "", null, null, null), REPO);
        assertThat(guide.configFiles()).isEmpty();
    }

    @Test
    void frontendAtTheRootGetsBuildSettingsForBothHosts() {
        var guide = DeploymentGuide.of(frontend("React + Vite", "", "npm run build", "dist"), REPO);
        assertThat(guide.configFiles()).containsOnlyKeys("netlify.toml", "vercel.json");
        assertThat(guide.netlifyConfig()).isEqualTo("[build]\n  command = \"npm run build\"\n  publish = \"dist\"\n");
        assertThat(guide.vercelConfig()).contains("\"buildCommand\": \"npm run build\"").contains("\"outputDirectory\": \"dist\"");
        assertThat(guide.vercelDeployUrl()).contains("vercel.com");
        assertThat(guide.netlifyDeployUrl()).contains("netlify.com");
    }

    @Test
    void frontendInAFolderNamesThatFolder() {
        var guide = DeploymentGuide.of(frontend("React + Vite", "client", "npm run build", "dist"), REPO);
        assertThat(guide.configFiles()).containsOnlyKeys("netlify.toml");
        assertThat(guide.netlifyConfig()).contains("base = \"client\"");
        assertThat(guide.instructions()).contains("client");
    }

    @Test
    void frameworksTheHostsKnowNeedNoSettings() {
        var guide = DeploymentGuide.of(frontend("Next.js", "", "npm run build", null), REPO);
        assertThat(guide.configFiles()).isEmpty();
        assertThat(guide.outputDirectory()).isEqualTo("Detected by the host");
        assertThat(guide.vercelDeployUrl()).isNotNull();
    }

    @Test
    void websiteInAFolderHasNothingToBuild() {
        var guide = DeploymentGuide.of(new Analysis("HTML/CSS/JavaScript", "Static website", "None", "FRONTEND", List.of(), true, false, "", "", null, "public", null), REPO);
        assertThat(guide.buildCommand()).isEqualTo("No build command required");
        assertThat(guide.netlifyConfig()).isEqualTo("[build]\n  publish = \"public\"\n");
        assertThat(guide.vercelConfig()).contains("\"outputDirectory\": \"public\"").doesNotContain("buildCommand");
    }

    @Test
    void springBootWithMavenIsBuiltByMaven() {
        var guide = DeploymentGuide.of(spring("Maven", "", "17"), REPO);
        assertThat(guide.configFiles()).containsOnlyKeys("Dockerfile");
        assertThat(guide.dockerfile()).contains("FROM maven:3.9-eclipse-temurin-17-alpine AS build").contains("FROM eclipse-temurin:17-jre-alpine")
                .contains("mvn -B -DskipTests package").contains("/app/target/*.jar");
        assertThat(guide.vercelDeployUrl()).as("Vercel cannot run Java").isNull();
        assertThat(guide.netlifyDeployUrl()).isNull();
    }

    @Test
    void springBootWithGradleIsBuiltByGradle() {
        var withWrapper = DeploymentGuide.of(spring("Gradle", "", "21", "build.gradle", "gradlew"), REPO);
        assertThat(withWrapper.dockerfile()).contains("FROM eclipse-temurin:21-jdk-alpine AS build").contains("./gradlew").contains("bootJar")
                .contains("/app/build/libs/*.jar").doesNotContain("mvn");
        assertThat(withWrapper.buildCommand()).isEqualTo("./gradlew bootJar");
        assertThat(DeploymentGuide.of(spring("Gradle", "", "21", "build.gradle"), REPO).dockerfile()).contains("FROM gradle:").contains("gradle --no-daemon bootJar");
    }

    @Test
    void dockerImageUsesTheNearestSupportedJavaVersion() {
        assertThat(DeploymentGuide.of(spring("Maven", "", "19"), REPO).dockerfile()).contains("temurin-21-alpine");
        assertThat(DeploymentGuide.of(spring("Maven", "", "25"), REPO).dockerfile()).contains("temurin-25-alpine");
        assertThat(DeploymentGuide.of(spring("Maven", "", null), REPO).dockerfile()).contains("temurin-21-alpine");
    }

    @Test
    void serverInAFolderKeepsItsDockerfileThere() {
        var guide = DeploymentGuide.of(spring("Maven", "backend", "21"), REPO);
        assertThat(guide.configFiles()).containsOnlyKeys("backend/Dockerfile");
        assertThat(guide.instructions()).contains("backend");
    }

    @Test
    void severalModulesNeedTheirOwnDockerfile() {
        var modules = new Analysis("Java", "Spring Boot", "Maven", "BACKEND", List.of("pom.xml"), true, false, "mvn package", "", null, null, "21");
        assertThat(DeploymentGuide.of(modules, REPO).configFiles()).isEmpty();
    }

    @Test
    void deployLinksNeedARepository() {
        assertThat(DeploymentGuide.of(frontend("React + Vite", "", "npm run build", "dist"), null).vercelDeployUrl()).isNull();
    }

    @Test
    void anythingElseGetsGeneralAdvice() {
        var guide = DeploymentGuide.of(new Analysis("Python", "Django", "pip", "BACKEND", List.of(), false, false, "", "", null, null, null), REPO);
        assertThat(guide.configFiles()).isEmpty();
        assertThat(guide.instructions()).isNotBlank();
        assertThat(guide.vercelDeployUrl()).isNull();
    }
}
