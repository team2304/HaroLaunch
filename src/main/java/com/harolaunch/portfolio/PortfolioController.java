package com.harolaunch.portfolio;

import java.time.Instant;
import java.util.List;
import com.harolaunch.auth.DeveloperAccount;
import com.harolaunch.auth.DeveloperAccountRepository;
import com.harolaunch.common.api.NotFoundException;
import com.harolaunch.project.ProjectRepository;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/portfolio")
public class PortfolioController {
    private final DeveloperAccountRepository accounts;
    private final ProjectRepository projects;
    private final JsonMapper json;

    public PortfolioController(DeveloperAccountRepository accounts, ProjectRepository projects, JsonMapper json) {
        this.accounts = accounts; this.projects = projects; this.json = json;
    }

    public record PublicProject(String name, String description, String language, String framework,
                                String buildTool, String repositoryUrl, String deploymentUrl, Instant publishedAt) {}
    public record PublicPortfolio(String displayName, String profileSlug, List<PublicProject> projects) {}

    @GetMapping("/{slug}")
    public PublicPortfolio get(@PathVariable String slug) {
        DeveloperAccount account = accounts.findByProfileSlug(slug)
                .orElseThrow(() -> new NotFoundException("Portfolio was not found."));
        List<PublicProject> published = projects.findAllByOwnerIdOrderByCreatedAtDesc(account.getId()).stream()
                .filter(project -> project.isPortfolioPublic())
                .map(project -> {
                    try {
                        var analysis = json.readTree(project.getAnalysisJson());
                        return new PublicProject(project.getName(), project.getDescription(), analysis.path("language").asString("Unknown"),
                                analysis.path("framework").asString("Unknown"), analysis.path("buildTool").asString("Unknown"),
                                project.getRepositoryUrl(), project.getDeploymentUrl(), project.getCreatedAt());
                    } catch (JacksonException exception) { throw new IllegalStateException("Could not load portfolio project.", exception); }
                }).toList();
        return new PublicPortfolio(account.getDisplayName(), account.getProfileSlug(), published);
    }
}
