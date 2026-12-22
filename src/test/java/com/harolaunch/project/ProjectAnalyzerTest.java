package com.harolaunch.project;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import com.harolaunch.project.ProjectAnalyzer.Analysis;
import com.harolaunch.support.Zips;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

class ProjectAnalyzerTest {
    private static final String SPRING_POM = "<project><parent><artifactId>spring-boot-starter-parent</artifactId></parent>"
            + "<properties><java.version>17</java.version></properties></project>";
    private static final String VITE_REACT = "{\"scripts\":{\"dev\":\"vite\",\"build\":\"vite build\"},"
            + "\"dependencies\":{\"react\":\"^19\"},\"devDependencies\":{\"vite\":\"^7\"}}";

    @TempDir Path dir;
    private final JsonMapper json = JsonMapper.builder().build();
    private final ProjectAnalyzer analyzer = new ProjectAnalyzer(json);

    /** Analyses a ZIP with these files, given as path, text, path, text… */
    private Analysis analyze(String... pathsAndTexts) throws Exception {
        try (ProjectArchive project = ProjectArchive.open(Files.write(dir.resolve("project.zip"), Zips.of(pathsAndTexts)))) {
            return analyzer.analyze(project);
        }
    }

    // ---- websites --------------------------------------------------------------------------------------------------

    @Test
    void plainWebsite() throws Exception {
        Analysis site = analyze("index.html", "", "css/style.css", "", "js/app.js", "");
        assertThat(site.framework()).isEqualTo("Static website");
        assertThat(site.language()).isEqualTo("HTML/CSS/JavaScript");
        assertThat(site.projectType()).isEqualTo("FRONTEND");
        assertThat(site.staticSite()).isTrue();
        assertThat(site.runCommand()).isEqualTo("Open index.html in a browser");
    }

    @Test
    void websiteWithHelperToolsIsStillStatic() throws Exception {
        assertThat(analyze("index.html", "", "tools/package.json", "{}", "resize.py", "print()").staticSite()).isTrue();
    }

    @Test
    void websiteInsideAFolderIsNotServedFromTheRoot() throws Exception {
        Analysis site = analyze("public/index.html", "", "public/app.js", "", "firebase.json", "{}");
        assertThat(site.framework()).isEqualTo("Static website");
        assertThat(site.staticSite()).isFalse();
        assertThat(site.buildCommand()).isNull();
        assertThat(site.outputDirectory()).isEqualTo("public");
        assertThat(site.runCommand()).isEqualTo("Open public/index.html in a browser");
    }

    @Test
    void phpPagesNeedAServer() throws Exception {
        Analysis site = analyze("index.html", "", "login.php", "<?php", "db.php", "<?php");
        assertThat(site.language()).isEqualTo("PHP");
        assertThat(site.staticSite()).isFalse();
    }

    // ---- JavaScript ------------------------------------------------------------------------------------------------

    @Test
    void reactWithVite() throws Exception {
        Analysis app = analyze("package.json", VITE_REACT, "vite.config.ts", "", "index.html", "", "src/App.tsx", "", "src/main.tsx", "");
        assertThat(app.framework()).isEqualTo("React + Vite");
        assertThat(app.language()).isEqualTo("TypeScript");
        assertThat(app.projectType()).isEqualTo("FRONTEND");
        assertThat(app.staticSite()).isFalse();
        assertThat(app.runCommand()).isEqualTo("npm install && npm run dev");
        assertThat(app.buildCommand()).isEqualTo("npm run build");
        assertThat(app.outputDirectory()).isEqualTo("dist");
    }

    @Test
    void createReactAppHasNoDevScript() throws Exception {
        Analysis app = analyze("package.json", "{\"scripts\":{\"start\":\"react-scripts start\",\"build\":\"react-scripts build\"},"
                + "\"dependencies\":{\"react\":\"^18\",\"react-scripts\":\"5\"}}", "public/index.html", "", "src/App.js", "");
        assertThat(app.framework()).isEqualTo("React");
        assertThat(app.language()).isEqualTo("JavaScript");
        assertThat(app.runCommand()).isEqualTo("npm install && npm start");
        assertThat(app.outputDirectory()).isEqualTo("build");
    }

    @Test
    void frameworksThatHostsBuildThemselves() throws Exception {
        assertThat(analyze("package.json", "{\"dependencies\":{\"next\":\"16\",\"react\":\"19\"}}", "app/page.tsx", "").framework()).isEqualTo("Next.js");
        assertThat(analyze("package.json", "{\"dependencies\":{\"@angular/core\":\"21\"}}", "angular.json", "{}").framework()).isEqualTo("Angular");
        Analysis vue = analyze("package.json", "{\"dependencies\":{\"vue\":\"3\"},\"devDependencies\":{\"vite\":\"7\"}}", "src/App.vue", "");
        assertThat(vue.framework()).isEqualTo("Vue");
        assertThat(vue.outputDirectory()).isEqualTo("dist");
    }

    @Test
    void expressServer() throws Exception {
        Analysis api = analyze("package.json", "{\"main\":\"server.js\",\"scripts\":{\"test\":\"exit 1\"},\"dependencies\":{\"express\":\"5\"}}", "server.js", "");
        assertThat(api.framework()).isEqualTo("Express");
        assertThat(api.projectType()).isEqualTo("BACKEND");
        assertThat(api.runCommand()).isEqualTo("npm install && node server.js");
    }

    @Test
    void lockFileDecidesThePackageManager() throws Exception {
        Analysis app = analyze("package.json", VITE_REACT, "pnpm-lock.yaml", "");
        assertThat(app.buildTool()).isEqualTo("pnpm");
        assertThat(app.runCommand()).isEqualTo("pnpm install && pnpm run dev");
        assertThat(app.buildCommand()).isEqualTo("pnpm run build");
        assertThat(analyze("package.json", VITE_REACT, "yarn.lock", "").runCommand()).isEqualTo("yarn install && yarn run dev");
    }

    @Test
    void clientAndServerFolders() throws Exception {
        Analysis app = analyze("backend/package.json", "{\"dependencies\":{\"express\":\"5\"}}", "backend/index.js", "",
                "frontend/package.json", VITE_REACT, "frontend/src/App.jsx", "", "README.md", "");
        assertThat(app.framework()).isEqualTo("React + Vite");
        assertThat(app.directory()).isEqualTo("frontend");
        assertThat(app.runCommand()).isEqualTo("cd frontend && npm install && npm run dev");
    }

    @Test
    void workspaceShowsTheFrameworkOfItsApp() throws Exception {
        Analysis app = analyze("package.json", "{\"workspaces\":[\"apps/*\"],\"scripts\":{\"dev\":\"turbo dev\"}}",
                "apps/web/package.json", "{\"dependencies\":{\"next\":\"16\"}}", "apps/web/app/page.tsx", "");
        assertThat(app.framework()).isEqualTo("Next.js");
        assertThat(app.directory()).isEmpty();
        assertThat(app.runCommand()).isEqualTo("npm install && npm run dev");
    }

    @Test
    void unreadablePackageJsonIsNotFatal() throws Exception {
        Analysis app = analyze("package.json", "{ not json", "index.js", "");
        assertThat(app.framework()).isEqualTo("Node.js");
        assertThat(app.runCommand()).isEqualTo("npm install && node index.js");
    }

    // ---- Java ------------------------------------------------------------------------------------------------------

    @Test
    void springBootWithMaven() throws Exception {
        Analysis app = analyze("pom.xml", SPRING_POM, "src/main/java/com/x/DemoApplication.java", "", "src/main/resources/static/index.html", "");
        assertThat(app.framework()).isEqualTo("Spring Boot");
        assertThat(app.language()).isEqualTo("Java");
        assertThat(app.buildTool()).isEqualTo("Maven");
        assertThat(app.projectType()).isEqualTo("BACKEND");
        assertThat(app.runCommand()).isEqualTo("mvn spring-boot:run");
        assertThat(app.javaVersion()).isEqualTo("17");
        assertThat(app.staticSite()).isFalse();
    }

    @Test
    void buildWrappersAreUsedWhenTheProjectHasThem() throws Exception {
        assertThat(analyze("pom.xml", SPRING_POM, "mvnw", "").runCommand()).isEqualTo("./mvnw spring-boot:run");
        String gradle = "plugins { id 'org.springframework.boot' version '4.0.0' }\njava { toolchain { languageVersion = JavaLanguageVersion.of(25) } }";
        Analysis withWrapper = analyze("build.gradle", gradle, "gradlew", "", "src/main/kotlin/App.kt", "");
        assertThat(withWrapper.runCommand()).isEqualTo("./gradlew bootRun");
        assertThat(withWrapper.language()).isEqualTo("Kotlin");
        assertThat(withWrapper.javaVersion()).isEqualTo("25");
        assertThat(analyze("build.gradle", gradle, "src/App.java", "").runCommand()).isEqualTo("gradle bootRun");
    }

    @Test
    void classNamedApplicationIsNotEnoughForSpringBoot() throws Exception {
        Analysis fx = analyze("pom.xml", "<artifactId>javafx-controls</artifactId><artifactId>javafx-maven-plugin</artifactId>",
                "src/main/java/com/x/HelloApplication.java", "");
        assertThat(fx.framework()).isEqualTo("JavaFX");
        assertThat(fx.runCommand()).isEqualTo("mvn javafx:run");
        Analysis plain = analyze("pom.xml", "<project/>", "src/main/java/com/x/MyApplication.java", "");
        assertThat(plain.framework()).isEqualTo("Java application");
        assertThat(plain.runCommand()).isEqualTo("mvn package");
        assertThat(plain.deploymentSupported()).isFalse();
    }

    @Test
    void backendAndFrontendFoldersAgreeOnOneStack() throws Exception {
        Analysis app = analyze("backend/pom.xml", SPRING_POM, "frontend/package.json", VITE_REACT, "README.md", "");
        assertThat(app.framework()).isEqualTo("Spring Boot");
        assertThat(app.projectType()).isEqualTo("BACKEND");
        assertThat(app.directory()).isEqualTo("backend");
        assertThat(app.runCommand()).isEqualTo("cd backend && mvn spring-boot:run");
    }

    @Test
    void androidApp() throws Exception {
        Analysis app = analyze("settings.gradle", "", "app/build.gradle", "", "app/src/main/AndroidManifest.xml", "", "app/src/main/java/A.kt", "");
        assertThat(app.framework()).isEqualTo("Android");
        assertThat(app.language()).isEqualTo("Kotlin");
        assertThat(app.deploymentSupported()).isFalse();
    }

    @Test
    void flutterIsNotAndroid() throws Exception {
        Analysis app = analyze("pubspec.yaml", "dependencies:\n  flutter:\n    sdk: flutter", "lib/main.dart", "",
                "android/build.gradle", "", "android/app/src/main/AndroidManifest.xml", "");
        assertThat(app.framework()).isEqualTo("Flutter");
        assertThat(app.language()).isEqualTo("Dart");
        assertThat(app.runCommand()).isEqualTo("flutter run");
    }

    // ---- Python ----------------------------------------------------------------------------------------------------

    @Test
    void scriptWithoutRequirementsHasNothingToInstall() throws Exception {
        Analysis script = analyze("main.py", "import tkinter", "scheduler.py", "");
        assertThat(script.language()).isEqualTo("Python");
        assertThat(script.framework()).isEqualTo("Python application");
        assertThat(script.buildTool()).isEqualTo("None");
        assertThat(script.projectType()).isEqualTo("UNKNOWN");
        assertThat(script.runCommand()).isEqualTo("python main.py");
        assertThat(analyze("chess.py", "", "README.md", "").runCommand()).isEqualTo("python chess.py");
    }

    @Test
    void pythonWebFrameworks() throws Exception {
        String install = "pip install -r requirements.txt && ";
        Analysis django = analyze("manage.py", "", "requirements.txt", "Django==5.2", "shop/settings.py", "");
        assertThat(django.framework()).isEqualTo("Django");
        assertThat(django.runCommand()).isEqualTo(install + "python manage.py runserver");
        Analysis fastApi = analyze("main.py", "from fastapi import FastAPI\napi = FastAPI()", "requirements.txt", "fastapi\nuvicorn");
        assertThat(fastApi.framework()).isEqualTo("FastAPI");
        assertThat(fastApi.projectType()).isEqualTo("BACKEND");
        assertThat(fastApi.runCommand()).isEqualTo(install + "uvicorn main:api --reload");
        Analysis flask = analyze("app.py", "from flask import Flask\napp = Flask(__name__)", "requirements.txt", "Flask");
        assertThat(flask.framework()).isEqualTo("Flask");
        assertThat(flask.runCommand()).isEqualTo(install + "flask --app app run");
        assertThat(analyze("app.py", "from flask import Flask\nif 1: app.run()", "index.html", "").runCommand()).isEqualTo("python app.py");
        assertThat(analyze("app.py", "", "requirements.txt", "streamlit").runCommand()).isEqualTo(install + "streamlit run app.py");
    }

    // ---- everything else -------------------------------------------------------------------------------------------

    @Test
    void otherLanguagesAreNamedByTheirFiles() throws Exception {
        assertThat(analyze("main.go", "", "go.mod", "").language()).isEqualTo("Go");
        assertThat(analyze("src/Main.java", "", "Game.iml", "").language()).isEqualTo("Java");
        Analysis c = analyze("scheduler.c", "", "docs/html/index.html", "", "Makefile", "");
        assertThat(c.language()).isEqualTo("C");
        assertThat(c.framework()).isEqualTo("Unknown");
        assertThat(c.runCommand()).isEqualTo("See the project files");
        assertThat(analyze("notes.txt", "").language()).isEqualTo("Unknown");
    }

    @Test
    void keyFilesAreListedFromTheRootDown() throws Exception {
        assertThat(analyze("tools/package.json", "{}", "package.json", "{}", ".github/workflows/ci.yml", "", "src/x.js", "").detectedFiles())
                .containsExactly("package.json", "tools/package.json", ".github/workflows/ci.yml");
    }

    @Test
    void analysisSavedByAnOlderVersionStillLoads() {
        Analysis spring = json.readValue("{\"language\":\"Java\",\"framework\":\"Spring Boot\",\"buildTool\":\"Maven\",\"projectType\":\"BACKEND\","
                + "\"detectedFiles\":[\"pom.xml\"],\"deploymentSupported\":true}", Analysis.class);
        assertThat(spring.staticSite()).isFalse();
        assertThat(spring.framework()).isEqualTo("Spring Boot");
        assertThat(spring.directory()).isEmpty();
        Analysis vite = json.readValue("{\"language\":\"JavaScript/TypeScript\",\"framework\":\"React + Vite\",\"buildTool\":\"npm\",\"projectType\":\"FRONTEND\","
                + "\"detectedFiles\":[],\"deploymentSupported\":true,\"staticSite\":false,\"runCommand\":\"npm install && npm run dev\"}", Analysis.class);
        assertThat(vite.buildCommand()).isEqualTo("npm run build");
        assertThat(vite.outputDirectory()).isEqualTo("dist");
    }
}
