<div align="center">

<img src="src/main/resources/static/favicon.svg" width="72" alt="HaroLaunch logo">

# HaroLaunch

**From a ZIP file to a live, shareable project.**

Upload your code. HaroLaunch detects the stack, writes the README, publishes it to GitHub, deploys it, and adds it to your developer portfolio.

[![CI](https://github.com/team2304/HaroLaunch/actions/workflows/ci.yml/badge.svg)](https://github.com/team2304/HaroLaunch/actions/workflows/ci.yml)
![Java 21](https://img.shields.io/badge/Java-21-orange?logo=openjdk)
![Spring Boot 4](https://img.shields.io/badge/Spring%20Boot-4.2-6DB33F?logo=springboot&logoColor=white)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-17-336791?logo=postgresql&logoColor=white)
![Docker](https://img.shields.io/badge/Docker-ready-2496ED?logo=docker&logoColor=white)

<img src="docs/screenshots/landing.png" alt="HaroLaunch landing page" width="900">

</div>

---

## Why

Finishing a side project is only half the job. Getting it **on GitHub with a decent README, deployed, and in front of recruiters** is a chore of its own: repo setup, docs, hosting config, a portfolio page. HaroLaunch turns those steps into one flow.

## How it works

```mermaid
flowchart LR
    A[📦 Upload ZIP] --> B[🔍 Analyze stack]
    B --> C[📝 Generate README]
    C --> D[🐙 Publish to GitHub]
    D --> E{Static site?}
    E -- yes --> F[🚀 GitHub Pages<br/>auto-enabled]
    E -- no --> G[▲ Vercel / ◆ Netlify<br/>one-click deploy]
    F --> H[🟢 Live check]
    G --> H
    H --> I[🌐 Public portfolio<br/>/u/your-name]
```

| Step | What happens |
|---|---|
| **Upload** | ZIP is validated (zip-slip, zip-bomb and size guards). Secrets (`.env`, keys) and junk folders (`node_modules`, `target`, `.venv`…) are dropped. A single wrapping folder is flattened. |
| **Analyze** | Detects Spring Boot, Java, React, Vite, Next.js, Vue, Angular, Django, Python web apps, Android and static sites from marker files. |
| **README** | Generates a README with a tech-stack table and the *real* run command for the stack. Editable, and can be regenerated with live and source links. |
| **Publish** | Creates (or updates) a GitHub repository with a single commit through the Git Data API. Runs on a bounded background worker pool. Keeps executable bits on `mvnw`/`gradlew`. Commits `netlify.toml`, `vercel.json` or a production `Dockerfile` when the project needs one. |
| **Deploy** | Public static sites go live on **GitHub Pages automatically**. Other frontends get **one-click Deploy to Vercel/Netlify**. Spring Boot gets a multi-stage Dockerfile. |
| **Showcase** | A profile-style overview with a year of launch activity, a live/down health badge, a launch checklist per project, and a public portfolio page at `/u/{slug}` with live previews and source buttons. |

## Screenshots

| Dashboard | Project detail |
|---|---|
| <img src="docs/screenshots/dashboard.png" alt="Dashboard"> | <img src="docs/screenshots/project-detail.png" alt="Project detail"> |

| Command menu (Ctrl/⌘ K) | Public portfolio |
|---|---|
| <img src="docs/screenshots/command-palette.png" alt="Command palette"> | <img src="docs/screenshots/portfolio.png" alt="Portfolio"> |

**Working in the dashboard:** `Ctrl/⌘ K` opens a command menu for jumping to any project, `N` starts a new project and `/` filters the project list. You can drop a ZIP file anywhere on the page to upload it. While a publish is running the dialog polls the real job status, and the result is kept under Activity.

## Architecture

```mermaid
flowchart TB
    subgraph Browser
        UI[Dashboard SPA<br/>vanilla JS]
        PF[Portfolio page<br/>/u/slug]
    end
    subgraph "Spring Boot 4 (Java 21)"
        SEC[Spring Security<br/>stateless JWT filter]
        AUTH[auth<br/>register · login · BCrypt]
        PROJ[project<br/>upload · analyze · README · deploy guide]
        WORK[[Async publishing pool<br/>2 workers · bounded queue]]
        GH[github<br/>GitHubPublisher → GitHubClient]
        DEP[deploy<br/>DeployLinks · LinkHealthChecker]
        PORT[portfolio<br/>public read API]
        ERR[ApiExceptionHandler<br/>RFC 7807 problem details]
    end
    DB[(PostgreSQL<br/>Flyway migrations)]
    FS[(Archive storage<br/>volume)]
    GHAPI[GitHub REST API<br/>Git Data · Pages]

    UI -->|Bearer JWT| SEC --> AUTH & PROJ & DEP
    PF --> PORT
    PROJ --> WORK --> GH --> GHAPI
    PROJ --> FS
    AUTH & PROJ & PORT --> DB
```

**Package layout** (`src/main/java/com/harolaunch`)

```
auth/        accounts, BCrypt hashing, JWT issue/verify
common/      security config, JWT filter, problem-detail error handling
project/     upload storage, stack analyzer, README generator, async publishing worker
github/      GitHubClient seam (HTTP impl) + GitHubPublisher (blobs → tree → commit → ref → Pages)
deploy/      Vercel/Netlify deploy links, SSRF-safe live-link health checker
portfolio/   public portfolio API and /u/{slug} page route
```

## Engineering highlights

- **Security first:** stateless JWT auth with a validated HMAC key and BCrypt passwords. Zip-slip and zip-bomb protection, secret files never published. GitHub tokens are used for a single job and **never stored or logged**. The link checker refuses loopback, private and link-local hosts (SSRF guard). Errors use RFC 7807 problem details, and internal messages never leak.
- **Asynchronous publishing:** a bounded `ThreadPoolTaskExecutor` (2 workers, queue of 20, back-pressure on overflow). Job state is persisted, and jobs interrupted by a restart are recovered on startup.
- **Testable design:** GitHub access sits behind a `GitHubClient` interface, so the full publish flow (repo root flattening, README replacement, executable modes, Pages enablement and failure handling) is unit-tested with Mockito and no network.
- **Correct HTTP semantics:** 404 for missing or foreign resources, 400 for bad input, 502 for upstream GitHub failures, 500 without leaking details.
- **Schema evolution:** versioned Flyway migrations (V1–V4), Hibernate in `validate` mode, and backward-compatible JSON for projects analyzed by older versions.
- **Ops-ready:** multi-stage Docker image running as a non-root user, Compose with health checks, Actuator health, and CI on every push.

## Tech stack

| Layer | Technology |
|---|---|
| Language | Java 21 (records, pattern matching, `var`) |
| Framework | Spring Boot 4.2: Web MVC, Security, Data JPA, Validation, Actuator |
| Database | PostgreSQL 17, Flyway, Hibernate 7 |
| Auth | JWT (jjwt 0.12), BCrypt |
| Integrations | GitHub REST API (Git Data, Pages), Vercel and Netlify deploy links |
| Frontend | Vanilla JavaScript single-page app with hash routing and no build step. Hand-written CSS in the style of a GitHub profile (Mona Sans, shields-style badges, a contribution-style activity graph) over a generated contour-map backdrop |
| Testing | JUnit 5, AssertJ, Mockito, MockMvc, embedded PostgreSQL for local runs |
| DevOps | Docker, Docker Compose, GitHub Actions |

## Run it

### Option 1: Docker (recommended)

```powershell
Copy-Item .env.example .env      # then set JWT_SECRET (see below)
docker compose up --build
```

Open <http://localhost:8080>. On Windows you can also double-click `Start-HaroLaunch.bat`, which creates the signing key, starts Docker and opens the browser. `Stop-HaroLaunch.bat` stops it while keeping your data.

Generate a `JWT_SECRET` (base64, at least 32 bytes):

```powershell
[Convert]::ToBase64String((1..48 | ForEach-Object { [byte](Get-Random -Maximum 256) }))
```

### Option 2: No Docker, no database install

Needs JDK 21 and Maven. This starts an embedded PostgreSQL and the app:

```bash
mvn -q test-compile exec:java -Dexec.mainClass=com.harolaunch.LocalDemoServer -Dexec.classpathScope=test
```

### Option 3: Your own PostgreSQL

Create a `harolaunch` database and user, fill in `.env`, then run `.\run-local.ps1`.

## Publishing to GitHub

Create a [fine-grained personal access token](https://github.com/settings/personal-access-tokens/new) with **Administration**, **Contents** and **Pages** set to read & write, then paste it into the publish dialog. HaroLaunch uses it for that publish only.

- **New repository:** created with your chosen visibility. A *public* static site goes live on `https://<you>.github.io/<repo>/` automatically (it can take a minute to appear).
- **Existing repository:** files are committed on top of the chosen branch. Files not in your upload are kept.
- **Limits:** 100 MB upload, 250 MB unpacked, 5,000 entries. Publishing allows up to 300 files / 50 MB, with no file over 20 MB.

## API

| Method | Path | Description |
|---|---|---|
| `POST` | `/api/v1/auth/register`, `/api/v1/auth/login` | Create an account or sign in (returns a JWT) |
| `GET` | `/api/v1/auth/me` | Current user |
| `GET` `POST` | `/api/v1/projects` | List projects / upload a ZIP (multipart) |
| `GET` `DELETE` | `/api/v1/projects/{id}` | Project detail / delete |
| `GET` | `/api/v1/projects/{id}/archive` | Download the original ZIP |
| `PUT` | `/api/v1/projects/{id}/readme` | Save an edited README |
| `POST` | `/api/v1/projects/{id}/readme/regenerate` | Rebuild the README with current links |
| `POST` | `/api/v1/projects/{id}/publish/github` | Start an async publish (202 + job) |
| `GET` | `/api/v1/publishing-jobs[/{id}]` | Job status, repo URL, live URL, notes |
| `GET` | `/api/v1/projects/{id}/deployment-guide` | Steps, configs, Vercel/Netlify links |
| `PUT` | `/api/v1/projects/{id}/deployment` | Save a live URL |
| `GET` | `/api/v1/projects/{id}/deployment/status` | Live/down health check |
| `PUT` | `/api/v1/projects/{id}/portfolio` | Show or hide on the public portfolio |
| `GET` | `/api/v1/portfolio/{slug}` | Public portfolio data |

## Tests

```bash
mvn verify
```

The tests cover ZIP hygiene and zip-slip rejection, stack detection, the full GitHub publish flow against a mocked client, Pages success, skip and failure paths, deploy links, SSRF-guarded health checks, README generation, error mapping and routing.

## Roadmap

- Sign in with GitHub (OAuth App) instead of personal access tokens
- Isolated build workers to deploy apps with a build step without leaving HaroLaunch
- Native hosting adapters (Render, Fly.io) with deployment status webhooks
- Custom portfolio themes and project screenshots

## Authors

Built by **Harshith Sakhamuri** and **Basha Sk** · Team 2304
