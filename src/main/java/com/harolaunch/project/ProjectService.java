package com.harolaunch.project;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import com.harolaunch.common.api.ConflictException;
import com.harolaunch.common.api.NotFoundException;
import com.harolaunch.deploy.LinkHealthChecker;
import com.harolaunch.github.GitHubPublisher;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.core.io.FileSystemResource;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

@Service
public class ProjectService {
    private final ProjectRepository projects;
    private final PublishingJobRepository jobs;
    private final ZipProjectStorage storage;
    private final ProjectAnalyzer analyzer;
    private final GitHubPublishingWorker publishingWorker;
    private final JsonMapper json;
    private final ReadmeGenerator readmeGenerator;
    private final LinkHealthChecker linkChecker;
    private static final System.Logger LOGGER = System.getLogger(ProjectService.class.getName());
    private static final int MAX_NAME_LENGTH = 120, MAX_FILENAME_LENGTH = 255, MAX_README_LENGTH = 50_000;

    public ProjectService(ProjectRepository projects, PublishingJobRepository jobs, ZipProjectStorage storage,
                          ProjectAnalyzer analyzer, GitHubPublishingWorker publishingWorker, JsonMapper json,
                          ReadmeGenerator readmeGenerator, LinkHealthChecker linkChecker) {
        this.projects = projects; this.jobs = jobs; this.storage = storage; this.analyzer = analyzer;
        this.publishingWorker = publishingWorker; this.json = json;
        this.readmeGenerator = readmeGenerator; this.linkChecker = linkChecker;
    }

    /** Without the READMEs: they can be 50 KB each, and only the page of a single project shows one. */
    public List<ProjectView> list(UUID ownerId) {
        return projects.findSummariesByOwnerIdOrderByCreatedAtDesc(ownerId).stream().map(project -> view(project, null)).toList();
    }

    public ProjectView get(UUID ownerId, UUID projectId) { return view(owned(ownerId, projectId)); }

    public Download archive(UUID ownerId, UUID projectId) {
        Project project = owned(ownerId, projectId);
        FileSystemResource file = new FileSystemResource(project.getArchivePath());
        if (!file.exists()) throw new NotFoundException("The uploaded archive is missing from storage.");
        return new Download(file, project.getOriginalFilename());
    }

    public void delete(UUID ownerId, UUID projectId) {
        Project project = owned(ownerId, projectId);
        if (jobs.existsByProjectIdAndStatus(projectId, "RUNNING"))
            throw new ConflictException("Wait for the active GitHub publish to finish before deleting this project.");
        projects.delete(project);
        try { storage.delete(Path.of(project.getArchivePath())); }
        catch (IOException exception) { LOGGER.log(System.Logger.Level.WARNING, "Could not remove archive for deleted project " + projectId, exception); }
    }

    public ProjectView upload(UUID ownerId, MultipartFile upload, String requestedName, String description) throws IOException {
        String filename = StringUtils.getFilename(StringUtils.cleanPath(String.valueOf(upload.getOriginalFilename())));
        String name = requestedName == null || requestedName.isBlank() ? nameFrom(filename) : requestedName.trim();
        if (name.isBlank() || name.length() > MAX_NAME_LENGTH) throw new IllegalArgumentException("Project name must be between 1 and 120 characters.");
        if (description != null && description.length() > 1000) throw new IllegalArgumentException("Description must be 1000 characters or fewer.");
        Path stored = storage.store(upload, UUID.randomUUID());
        try (ProjectArchive archive = ProjectArchive.open(stored)) {
            ProjectAnalyzer.Analysis analysis = analyzer.analyze(archive);
            Project project = projects.save(new Project(ownerId, name, description == null ? "" : description.trim(),
                    filename.substring(Math.max(0, filename.length() - MAX_FILENAME_LENGTH)), stored.toString(), json.writeValueAsString(analysis),
                    ownReadme(archive).orElseGet(() -> readmeGenerator.generate(name, description, analysis, null, null))));
            return view(project);
        } catch (IOException | RuntimeException exception) {
            storage.delete(stored);
            throw exception;
        }
    }

    private static String nameFrom(String filename) {
        String name = filename.replaceAll("(?i)\\.zip$", "").replaceAll("[_-]+", " ").trim();
        return name.substring(0, Math.min(name.length(), MAX_NAME_LENGTH)).trim();
    }

    /** The README the developer already wrote, unless it is empty or too long to be edited here. */
    private static Optional<String> ownReadme(ProjectArchive archive) throws IOException {
        for (String file : archive.files()) {
            if (!file.equalsIgnoreCase("README.md")) continue;
            String text = archive.text(file);
            if (!text.isBlank() && text.length() <= MAX_README_LENGTH && text.indexOf('\0') < 0) return Optional.of(text);
        }
        return Optional.empty();
    }

    @Transactional
    public ProjectView updateReadme(UUID ownerId, UUID projectId, String readme) {
        if (readme == null || readme.isBlank() || readme.length() > MAX_README_LENGTH)
            throw new IllegalArgumentException("README must contain 1 to 50,000 characters.");
        Project project = owned(ownerId, projectId);
        project.setReadmeContent(readme);
        return view(project);
    }

    public List<PublishingJob> jobs(UUID ownerId) { return jobs.findAllByOwnerIdOrderByCreatedAtDesc(ownerId); }

    public PublishingJob publish(UUID ownerId, UUID projectId, String token, GitHubPublisher.Options options) {
        Project project = owned(ownerId, projectId);
        Map<String, String> deployFiles = deploymentGuide(project).configFiles();
        PublishingJob job;
        try { job = jobs.save(new PublishingJob(projectId, ownerId)); }
        catch (DataIntegrityViolationException exception) { // the database allows one running job per project
            throw new ConflictException("This project is already being published. Wait until it has finished.");
        }
        try {
            publishingWorker.publish(ownerId, projectId, job.getId(), token, options, deployFiles);
        } catch (TaskRejectedException exception) {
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

    @Transactional
    public ProjectView setDeploymentUrl(UUID ownerId, UUID projectId, String url) {
        if (!isHttpsAddress(url)) throw new IllegalArgumentException("Enter a valid HTTPS deployment URL.");
        Project project = owned(ownerId, projectId);
        project.setDeploymentUrl(url);
        return view(project);
    }

    private static boolean isHttpsAddress(String url) {
        if (url == null || !url.startsWith("https://") || url.length() > 500) return false;
        try { return new URI(url).getHost() != null; }
        catch (URISyntaxException exception) { return false; }
    }

    @Transactional
    public ProjectView setPortfolioVisibility(UUID ownerId, UUID projectId, boolean visible) {
        Project project = owned(ownerId, projectId);
        project.setPortfolioPublic(visible);
        return view(project);
    }

    @Transactional
    public ProjectView regenerateReadme(UUID ownerId, UUID projectId) {
        Project project = owned(ownerId, projectId);
        project.setReadmeContent(readmeGenerator.generate(project.getName(), project.getDescription(), analysis(project),
                project.getRepositoryUrl(), project.getDeploymentUrl()));
        return view(project);
    }

    public LinkHealthChecker.Health deploymentStatus(UUID ownerId, UUID projectId) {
        return linkChecker.check(owned(ownerId, projectId).getDeploymentUrl());
    }

    public DeploymentGuide deploymentGuide(UUID ownerId, UUID projectId) { return deploymentGuide(owned(ownerId, projectId)); }

    private DeploymentGuide deploymentGuide(Project project) { return DeploymentGuide.of(analysis(project), project.getRepositoryUrl()); }

    private ProjectAnalyzer.Analysis analysis(Project project) {
        try { return json.readValue(project.getAnalysisJson(), ProjectAnalyzer.Analysis.class); }
        catch (JacksonException exception) { throw new IllegalStateException("Could not load project analysis.", exception); }
    }

    private Project owned(UUID ownerId, UUID projectId) {
        return projects.findByIdAndOwnerId(projectId, ownerId)
                .orElseThrow(() -> new NotFoundException("Project was not found."));
    }

    private ProjectView view(Project project) { return view(project, project.getReadmeContent()); }

    private ProjectView view(ProjectSummary project, String readme) {
        try {
            return new ProjectView(project.getId(), project.getName(), project.getDescription(), project.getOriginalFilename(),
                    json.readTree(project.getAnalysisJson()), readme, project.getRepositoryUrl(),
                    project.getDeploymentUrl(), project.isPortfolioPublic(), project.getCreatedAt());
        } catch (JacksonException exception) { throw new IllegalStateException("Could not load project analysis.", exception); }
    }

    public record ProjectView(UUID id, String name, String description, String originalFilename, JsonNode analysis,
                              @JsonInclude(JsonInclude.Include.NON_NULL) String readme,
                              String repositoryUrl, String deploymentUrl, boolean portfolioPublic, java.time.Instant createdAt) {}
    public record Download(FileSystemResource file, String filename) {}
}
