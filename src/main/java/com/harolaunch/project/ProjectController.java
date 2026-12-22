package com.harolaunch.project;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import com.harolaunch.github.GitHubPublisher;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.core.io.Resource;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1")
public class ProjectController {
    private final ProjectService projects;
    public ProjectController(ProjectService projects) { this.projects = projects; }

    private static final String README_MESSAGE = "README must contain 1 to 50,000 characters.";

    public record ReadmeRequest(@NotBlank(message = README_MESSAGE) @Size(max = 50000, message = README_MESSAGE) String readme) {}
    public record PublishRequest(@NotBlank @Size(max = 500) String githubToken,
                                 @Size(max = 100) String repositoryName,
                                 @Size(max = 500) String description, boolean isPrivate,
                                 @Size(max = 150) String existingRepository,
                                 @Size(max = 100) String branch) {}
    public record DeploymentRequest(@NotBlank @Size(max = 500) String deploymentUrl) {}
    public record PortfolioRequest(boolean publiclyVisible) {}

    @GetMapping("/projects") List<ProjectService.ProjectView> list(Authentication auth) {
        return projects.list(ownerId(auth));
    }

    @GetMapping("/projects/{id}") ProjectService.ProjectView get(Authentication auth, @PathVariable UUID id) {
        return projects.get(ownerId(auth), id);
    }

    @GetMapping("/projects/{id}/archive")
    ResponseEntity<Resource> archive(Authentication auth, @PathVariable UUID id) {
        ProjectService.Download archive = projects.archive(ownerId(auth), id);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(archive.filename(), StandardCharsets.UTF_8).build().toString())
                .body(archive.file());
    }

    @DeleteMapping("/projects/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(Authentication auth, @PathVariable UUID id) { projects.delete(ownerId(auth), id); }

    @PostMapping(value = "/projects", consumes = "multipart/form-data")
    @ResponseStatus(HttpStatus.CREATED)
    ProjectService.ProjectView upload(Authentication auth, @RequestPart("file") MultipartFile file,
            @RequestParam(required = false) String name, @RequestParam(required = false) String description) throws IOException {
        return projects.upload(ownerId(auth), file, name, description);
    }

    @PutMapping("/projects/{id}/readme")
    ProjectService.ProjectView updateReadme(Authentication auth, @PathVariable UUID id, @Valid @RequestBody ReadmeRequest body) {
        return projects.updateReadme(ownerId(auth), id, body.readme());
    }

    @PostMapping("/projects/{id}/publish/github")
    @ResponseStatus(HttpStatus.ACCEPTED)
    PublishingJob publish(Authentication auth, @PathVariable UUID id, @Valid @RequestBody PublishRequest body) {
        return projects.publish(ownerId(auth), id, body.githubToken(),
                new GitHubPublisher.Options(body.repositoryName(), body.description(), body.isPrivate(), body.branch(), body.existingRepository()));
    }

    @GetMapping("/publishing-jobs") List<PublishingJob> jobs(Authentication auth) {
        return projects.jobs(ownerId(auth));
    }

    @GetMapping("/publishing-jobs/{id}") PublishingJob job(Authentication auth, @PathVariable UUID id) {
        return projects.getJob(ownerId(auth), id);
    }

    @PutMapping("/projects/{id}/deployment")
    ProjectService.ProjectView deployment(Authentication auth, @PathVariable UUID id, @Valid @RequestBody DeploymentRequest body) {
        return projects.setDeploymentUrl(ownerId(auth), id, body.deploymentUrl());
    }

    @PutMapping("/projects/{id}/portfolio")
    ProjectService.ProjectView portfolio(Authentication auth, @PathVariable UUID id, @RequestBody PortfolioRequest body) {
        return projects.setPortfolioVisibility(ownerId(auth), id, body.publiclyVisible());
    }

    @GetMapping("/projects/{id}/deployment/status")
    com.harolaunch.deploy.LinkHealthChecker.Health deploymentStatus(Authentication auth, @PathVariable UUID id) {
        return projects.deploymentStatus(ownerId(auth), id);
    }

    @PostMapping("/projects/{id}/readme/regenerate")
    ProjectService.ProjectView regenerateReadme(Authentication auth, @PathVariable UUID id) {
        return projects.regenerateReadme(ownerId(auth), id);
    }

    @GetMapping("/projects/{id}/deployment-guide")
    DeploymentGuide deploymentGuide(Authentication auth, @PathVariable UUID id) {
        return projects.deploymentGuide(ownerId(auth), id);
    }

    private UUID ownerId(Authentication auth) { return UUID.fromString(auth.getName()); }
}
