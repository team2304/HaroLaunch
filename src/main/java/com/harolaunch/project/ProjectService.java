package com.harolaunch.project;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import com.harolaunch.common.api.NotFoundException;
import com.harolaunch.github.GitHubPublisher;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.core.io.FileSystemResource;
import org.springframework.web.multipart.MultipartFile;

@Service
public class ProjectService {
    private final ProjectRepository projects;
    private final PublishingJobRepository jobs;
    private final ZipProjectStorage storage;
    private final ProjectAnalyzer analyzer;
    private final GitHubPublishingWorker publishingWorker;
    private final JsonMapper json;
    private static final System.Logger LOGGER = System.getLogger(ProjectService.class.getName());

    public ProjectService(ProjectRepository projects, PublishingJobRepository jobs, ZipProjectStorage storage,
                          ProjectAnalyzer analyzer, GitHubPublishingWorker publishingWorker, JsonMapper json) {
        this.projects = projects; this.jobs = jobs; this.storage = storage; this.analyzer = analyzer;
        this.publishingWorker = publishingWorker; this.json = json;
    }

    public List<ProjectView> list(UUID ownerId) {
        return projects.findAllByOwnerIdOrderByCreatedAtDesc(ownerId).stream().map(this::view).toList();
    }

    public ProjectView get(UUID ownerId, UUID projectId) { return view(owned(ownerId, projectId)); }

    public ProjectArchive archive(UUID ownerId, UUID projectId) {
        Project project = owned(ownerId, projectId);
        Path path = Path.of(project.getArchivePath()).toAbsolutePath().normalize();
        if (!Files.isRegularFile(path)) throw new IllegalStateException("The uploaded project archive is missing from storage.");
        String filename = Path.of(project.getOriginalFilename()).getFileName().toString().replaceAll("[\\r\\n\\\"]", "_");
        return new ProjectArchive(new FileSystemResource(path), filename);
    }

    public void delete(UUID ownerId, UUID projectId) {
        Project project = owned(ownerId, projectId);
        if (jobs.existsByProjectIdAndStatus(projectId, "RUNNING"))
            throw new IllegalArgumentException("Wait for the active GitHub publish to finish before deleting this project.");
        projects.delete(project);
        try { Files.deleteIfExists(Path.of(project.getArchivePath())); }
        catch (IOException exception) { LOGGER.log(System.Logger.Level.WARNING, "Could not remove archive for deleted project " + projectId, exception); }
    }

    public ProjectView upload(UUID ownerId, MultipartFile archive, String requestedName, String description) throws IOException {
        String safeOriginal = archive.getOriginalFilename() == null ? "project.zip" : archive.getOriginalFilename();
        String projectName = requestedName == null || requestedName.isBlank()
                ? safeOriginal.replaceAll("(?i)\\.zip$", "").replaceAll("[_-]+", " ").trim() : requestedName.trim();
        if (projectName.isBlank() || projectName.length() > 120) throw new IllegalArgumentException("Project name must be between 1 and 120 characters.");
        if (description != null && description.length() > 1000) throw new IllegalArgumentException("Description must be 1000 characters or fewer.");
        UUID archiveId = UUID.randomUUID();
        ZipProjectStorage.StoredArchive stored = storage.store(archive, archiveId);
        ProjectAnalyzer.Analysis analysis = analyzer.analyze(stored.files());
        String readme = generateReadme(projectName, description, analysis);
        try {
            Project project = projects.save(new Project(ownerId, projectName, description == null ? "" : description.trim(),
                    safeOriginal, stored.path().toString(), json.writeValueAsString(analysis), readme));
            return view(project);
        } catch (RuntimeException exception) {
            java.nio.file.Files.deleteIfExists(stored.path());
            throw exception;
        }
    }

    public ProjectView updateReadme(UUID ownerId, UUID projectId, String readme) {
        if (readme == null || readme.isBlank() || readme.length() > 50000)
            throw new IllegalArgumentException("README must contain 1 to 50,000 characters.");
        Project project = owned(ownerId, projectId);
        project.setReadmeContent(readme);
        return view(projects.save(project));
    }

    public List<PublishingJob> jobs(UUID ownerId) { return jobs.findAllByOwnerIdOrderByCreatedAtDesc(ownerId); }

    public PublishingJob publish(UUID ownerId, UUID projectId, String token, GitHubPublisher.Options options) {
        Project project = owned(ownerId, projectId);
        PublishingJob job = jobs.save(new PublishingJob(project.getId(), ownerId));
        try {
            publishingWorker.publish(ownerId, projectId, job.getId(), token, options, java.util.Map.of());
        } catch (RuntimeException exception) {
            job.fail("The publishing queue is full. Please try again shortly.");
            jobs.save(job);
        }
        return job;
    }

    public PublishingJob getJob(UUID ownerId, UUID jobId) {
        return jobs.findByIdAndOwnerId(jobId, ownerId)
                .orElseThrow(() -> new NotFoundException("Publishing job was not found."));
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recoverInterruptedJobs() {
        for (PublishingJob job : jobs.findAllByStatus("RUNNING")) {
            job.fail("The server restarted before this publish finished. Start a new publish attempt.");
            jobs.save(job);
        }
    }

    public ProjectView setDeploymentUrl(UUID ownerId, UUID projectId, String url) {
        if (url == null || !url.matches("https://[A-Za-z0-9._~:/?#\\[\\]@!$&'()*+,;=%-]{1,490}"))
            throw new IllegalArgumentException("Enter a valid HTTPS deployment URL.");
        Project project = owned(ownerId, projectId);
        project.setDeploymentUrl(url);
        return view(projects.save(project));
    }

    public ProjectView setPortfolioVisibility(UUID ownerId, UUID projectId, boolean visible) {
        Project project = owned(ownerId, projectId);
        project.setPortfolioPublic(visible);
        return view(projects.save(project));
    }

    public DeploymentGuide deploymentGuide(UUID ownerId, UUID projectId) {
        Project project = owned(ownerId, projectId);
        ProjectAnalyzer.Analysis analysis;
        try { analysis = json.readValue(project.getAnalysisJson(), ProjectAnalyzer.Analysis.class); }
        catch (JacksonException exception) { throw new IllegalStateException("Could not load project analysis.", exception); }
        if (analysis.projectType().equals("FRONTEND")) {
            String command = analysis.buildTool().equals("npm") ? "npm install && npm run build" : "No build command required";
            String output = analysis.framework().contains("Vite") || analysis.framework().contains("React") ? "dist" : ".";
            String steps = "1. Push the repository to GitHub.\n2. In Netlify or Vercel, import the repository.\n3. Use build command: " + command
                    + "\n4. Set publish directory to: " + output + "\n5. Deploy and paste the HTTPS URL into HaroLaunch.";
            String netlify = analysis.buildTool().equals("npm") ? "[build]\n  command = \"" + command + "\"\n  publish = \"" + output + "\"\n"
                    : "[build]\n  publish = \".\"\n";
            String vercel = analysis.buildTool().equals("npm") ? "{\n  \"buildCommand\": \"" + command + "\",\n  \"outputDirectory\": \"" + output + "\"\n}\n"
                    : "{\n  \"outputDirectory\": \".\"\n}\n";
            return new DeploymentGuide(analysis.projectType(), command, output, steps, netlify, vercel, "");
        }
        if (analysis.framework().equals("Spring Boot")) {
            String dockerfile = "FROM maven:3.9-eclipse-temurin-21-alpine AS build\nWORKDIR /app\nCOPY pom.xml .\nCOPY src ./src\nRUN mvn -B -DskipTests package\n"
                    + "FROM eclipse-temurin:21-jre-alpine\nWORKDIR /app\nCOPY --from=build /app/target/*.jar app.jar\nEXPOSE 8080\nENTRYPOINT [\"java\",\"-jar\",\"/app/app.jar\"]\n";
            return new DeploymentGuide(analysis.projectType(), "mvn -DskipTests package", "target/*.jar",
                    "1. Commit this Dockerfile at the project root.\n2. Configure DATABASE_URL and other secrets in the host dashboard.\n3. Connect the repository to a container host.\n4. Deploy, then paste the HTTPS URL into HaroLaunch.", "", "", dockerfile);
        }
        return new DeploymentGuide(analysis.projectType(), "Review the detected build files", "",
                "Choose a host that supports this project's runtime. Configure secrets in that host's dashboard, deploy from GitHub, and save the HTTPS URL here.", "", "", "");
    }

    private Project owned(UUID ownerId, UUID projectId) {
        return projects.findByIdAndOwnerId(projectId, ownerId)
                .orElseThrow(() -> new NotFoundException("Project was not found."));
    }

    private ProjectView view(Project project) {
        try {
            return new ProjectView(project.getId(), project.getName(), project.getDescription(), project.getOriginalFilename(),
                    json.readTree(project.getAnalysisJson()), project.getReadmeContent(), project.getRepositoryUrl(),
                    project.getDeploymentUrl(), project.isPortfolioPublic(), project.getCreatedAt());
        } catch (JacksonException exception) { throw new IllegalStateException("Could not load project analysis.", exception); }
    }

    private String generateReadme(String name, String description, ProjectAnalyzer.Analysis analysis) {
        String summary = description == null || description.isBlank() ? "Project published with HaroLaunch." : description.trim();
        return "# " + name + "\n\n" + summary + "\n\n## Technology\n\n- Language: " + analysis.language()
                + "\n- Framework: " + analysis.framework() + "\n- Build tool: " + analysis.buildTool()
                + "\n\n## Getting started\n\nSee the project files for setup instructions.\n\n## Deployment\n\nAdd your live application URL here after deployment.\n";
    }

    public record ProjectView(UUID id, String name, String description, String originalFilename,
                              JsonNode analysis, String readme,
                              String repositoryUrl, String deploymentUrl, boolean portfolioPublic, java.time.Instant createdAt) {}
    public record ProjectArchive(FileSystemResource resource, String filename) {}
    public record DeploymentGuide(String projectType, String buildCommand, String outputDirectory,
                                  String instructions, String netlifyConfig, String vercelConfig, String dockerfile) {}
}
