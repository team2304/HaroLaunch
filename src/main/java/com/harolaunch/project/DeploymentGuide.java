package com.harolaunch.project;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.IntStream;
import com.harolaunch.deploy.DeployLinks;
import com.harolaunch.project.ProjectAnalyzer.Analysis;

/**
 * How to put a project online, for its detected stack.
 *
 * @param configFiles files added to the repository when publishing, unless the project has its own
 */
public record DeploymentGuide(String projectType, String buildCommand, String outputDirectory, String instructions,
                              String netlifyConfig, String vercelConfig, String dockerfile,
                              String vercelDeployUrl, String netlifyDeployUrl, Map<String, String> configFiles) {
    private static final int DEFAULT_JAVA = 21;

    public static DeploymentGuide of(Analysis analysis, String repositoryUrl) {
        if (analysis.staticSite()) return website(analysis, repositoryUrl);
        if (analysis.projectType().equals("FRONTEND")) return frontend(analysis, repositoryUrl);
        if (analysis.framework().equals("Spring Boot")) return springBoot(analysis);
        return new DeploymentGuide(analysis.projectType(), "Review the detected build files", "",
                "Choose a host that supports this project's runtime. Configure secrets in that host's dashboard, deploy from GitHub, and save the HTTPS URL here.",
                "", "", "", null, null, Map.of());
    }

    private static DeploymentGuide website(Analysis analysis, String repositoryUrl) {
        // Without this file GitHub Pages runs Jekyll, which leaves out every file and folder starting with an underscore.
        Map<String, String> files = analysis.detectedFiles().contains("_config.yml") ? Map.of()
                : Map.of(".nojekyll", "Tells GitHub Pages to serve these files as they are.\n");
        return new DeploymentGuide(analysis.projectType(), "No build command required", ".",
                "1. Publish to a PUBLIC GitHub repository.\n2. HaroLaunch enables GitHub Pages automatically and saves the live URL.\n"
                        + "3. Prefer another host? Use the Vercel or Netlify button. No build settings are needed.",
                "", "", "", DeployLinks.vercel(repositoryUrl), DeployLinks.netlify(repositoryUrl), files);
    }

    private static DeploymentGuide frontend(Analysis analysis, String repositoryUrl) {
        String folder = analysis.directory(), command = analysis.buildCommand(), output = analysis.outputDirectory();
        boolean nothingToBuild = analysis.framework().equals(ProjectAnalyzer.WEBSITE);
        String shownCommand = nothingToBuild ? "No build command required" : command == null ? "Detected by the host" : command;
        String shownOutput = output == null ? "Detected by the host" : output;
        String instructions = "1. Publish the project to GitHub.\n2. Click Deploy to Vercel or Deploy to Netlify and import the repository.\n"
                + (folder.isEmpty() ? "" : "   Root directory: " + folder + "\n")
                + "3. Build command: " + shownCommand + "\n4. Output directory: " + shownOutput + "\n5. Deploy, then paste the HTTPS URL into HaroLaunch.";

        String netlify = "", vercel = "";
        Map<String, String> files = new LinkedHashMap<>();
        if (output != null && (command != null || nothingToBuild)) {
            netlify = "[build]\n" + (folder.isEmpty() ? "" : "  base = \"" + folder + "\"\n") + (command == null ? "" : "  command = \"" + command + "\"\n")
                    + "  publish = \"" + output + "\"\n";
            files.put("netlify.toml", netlify);
            if (folder.isEmpty()) { // Vercel's root directory is a project setting and cannot be written in this file
                vercel = "{\n" + (command == null ? "" : "  \"buildCommand\": \"" + command + "\",\n") + "  \"outputDirectory\": \"" + output + "\"\n}\n";
                files.put("vercel.json", vercel);
            }
        }
        return new DeploymentGuide(analysis.projectType(), shownCommand, shownOutput, instructions, netlify, vercel, "",
                DeployLinks.vercel(repositoryUrl), DeployLinks.netlify(repositoryUrl), files);
    }

    private static DeploymentGuide springBoot(Analysis analysis) {
        boolean maven = analysis.buildTool().equals("Maven"), oneModule = analysis.buildCommand() != null;
        String folder = analysis.directory(), prefix = folder.isEmpty() ? "" : folder + "/";
        String dockerfile = oneModule ? dockerfile(maven, analysis.detectedFiles().contains(prefix + "gradlew"), javaImage(analysis.javaVersion())) : "";
        String instructions = "1. Publish to GitHub. "
                + (oneModule ? "HaroLaunch adds a production Dockerfile if the project has none." : "Add a Dockerfile to the module you want to run.")
                + "\n2. Create a Web Service on Render, Railway or Fly.io from the repository" + (folder.isEmpty() ? "" : ", with " + folder + " as its root directory") + ".\n"
                + "3. Configure the database and other secrets in the host's dashboard.\n4. Deploy, then paste the HTTPS URL into HaroLaunch.";
        return new DeploymentGuide(analysis.projectType(), oneModule ? analysis.buildCommand() : analysis.runCommand(), maven ? "target/*.jar" : "build/libs/*.jar",
                instructions, "", "", dockerfile, null, null, oneModule ? Map.of(prefix + "Dockerfile", dockerfile) : Map.of());
    }

    private static String dockerfile(boolean maven, boolean gradleWrapper, String java) {
        String image = maven ? "maven:3.9-eclipse-temurin-" + java + "-alpine" : gradleWrapper ? "eclipse-temurin:" + java + "-jdk-alpine" : "gradle:jdk" + java + "-alpine";
        String build = maven ? "mvn -B -DskipTests package" : (gradleWrapper ? "./gradlew" : "gradle") + " --no-daemon bootJar";
        // Hosts such as Render and Railway announce the port to listen on in PORT.
        return "FROM " + image + " AS build\nWORKDIR /app\nCOPY . .\nRUN " + build + "\n\n"
                + "FROM eclipse-temurin:" + java + "-jre-alpine\nWORKDIR /app\nCOPY --from=build /app/" + (maven ? "target" : "build/libs") + "/*.jar app.jar\n"
                + "EXPOSE 8080\nENTRYPOINT [\"sh\", \"-c\", \"SERVER_PORT=${PORT:-8080} exec java -XX:MaxRAMPercentage=75 -jar app.jar\"]\n";
    }

    /** The oldest long-term release that can build the project, because only those have images for every tool. */
    private static String javaImage(String version) {
        int wanted = version == null ? DEFAULT_JAVA : Integer.parseInt(version);
        return String.valueOf(IntStream.of(8, 11, 17, 21, 25).filter(release -> release >= wanted).findFirst().orElse(wanted));
    }
}
