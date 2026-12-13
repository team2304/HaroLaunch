# HaroLaunch

HaroLaunch is a developer project launchpad. This first runnable release includes the account system, web dashboard, ZIP upload and project analyzer, generated/editable README, GitHub repository publishing, publishing history, and a place to save a live deployment URL.

## What this release does

- Creates developer accounts and signs users in with short-lived bearer tokens.
- Stores users, projects, and publishing history in PostgreSQL with Flyway migrations.
- Accepts ZIP uploads, rejects unsafe paths, ignores common credential files, and analyzes common Java, JavaScript, Python, and static web project markers.
- Generates an editable README and publishes a project to a new or existing GitHub repository.
- Lets a developer save the live URL after deploying with a hosting provider.
- Creates a shareable public portfolio page; projects only appear after the owner explicitly makes them public.
- Generates manual hosting steps and starter configuration for static sites and Spring Boot apps.
- Runs GitHub publishing in a bounded background worker pool, persists job results, and records interrupted jobs after a restart.
- Includes one-click Windows start/stop launchers, project search and sorting, archive download, and project deletion.

Projects belong to the signed-in account. Uploaded archives are stored under `./data/projects` when running locally, or in a Docker volume with Compose. Keep backups of this folder and the database if you need to preserve uploaded project archives.

## Run with Docker Desktop (recommended on Windows)

Install Docker Desktop once. After that, start HaroLaunch by double-clicking `Start-HaroLaunch.bat`. The launcher opens Docker Desktop if it is installed but stopped, creates a signing key if needed, builds and starts the app and private database, waits for the health endpoint, then opens the site in your browser. The first build needs an internet connection to download Maven dependencies; later starts use Docker's cached image unless the source changes.

Double-click `Stop-HaroLaunch.bat` when you are done. It stops the containers while preserving your account data and uploaded project archives.

For a manual start, open PowerShell in this folder.

1. Create a local environment file:

   ```powershell
   Copy-Item .env.example .env
   ```

2. Generate a private signing key and put it in `.env`:

   ```powershell
   $bytes = New-Object byte[] 48
   $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
   $rng.GetBytes($bytes)
   $secret = [Convert]::ToBase64String($bytes)
   (Get-Content .env) -replace '^JWT_SECRET=.*$', "JWT_SECRET=$secret" | Set-Content -Encoding ascii .env
   $rng.Dispose()
   ```

3. Build and start HaroLaunch and PostgreSQL:

   ```powershell
   docker compose up --build
   ```

4. Open [http://localhost:8080](http://localhost:8080), create an account, and upload a ZIP file.

Keep that terminal open while using the app. To stop the app, press **Ctrl+C**. The database and uploaded archives are kept in Docker volumes for the next run.

## Run without Docker

Install JDK 21, Maven 3.6.3 or newer, and PostgreSQL 17. Create a database and user named `harolaunch`, then open PowerShell in this folder:

```powershell
Copy-Item .env.example .env
```

Generate a secret, then replace the `JWT_SECRET` value in `.env` with the output:

```powershell
$bytes = New-Object byte[] 48
$rng = [Security.Cryptography.RandomNumberGenerator]::Create()
$rng.GetBytes($bytes)
[Convert]::ToBase64String($bytes)
$rng.Dispose()
```

Set `DATABASE_PASSWORD` in `.env` to the local PostgreSQL password and start the app:

```powershell
.\run-local.ps1
```

Flyway creates the database tables on first startup. Browse to [http://localhost:8080](http://localhost:8080). The `JWT_SECRET` needs to stay the same between restarts. Never commit `.env` or a real signing key.

## Publish to GitHub

When publishing, HaroLaunch asks for a GitHub token and uses it for that request only. It does not save the token. Create a fine-grained personal access token for your account with repository creation permission and repository contents write permission, then enter it in the publish dialog. Select access that lets the token reach the newly created repository. GitHub may require the token to be approved by an organization owner. See [GitHub's token permission guide](https://docs.github.com/en/rest/authentication/permissions-required-for-fine-grained-personal-access-tokens) and [repository API documentation](https://docs.github.com/en/rest/repos/repos).

For an existing repository, provide its `owner/name` and a token with write access. HaroLaunch updates the selected branch with one commit; files that are not present in the uploaded project remain unchanged. Keep new repositories private by default in the dialog. ZIP files are limited to 100 MB upload size, 250 MB expanded size, and 5,000 entries. GitHub publishing has a lower limit of 300 files and 50 MB total, with no file over 20 MB. Common `.env*`, `.git`, key, certificate, and keystore files are excluded from GitHub uploads.

## API overview

- `POST /api/v1/auth/register` and `POST /api/v1/auth/login`
- `GET /api/v1/auth/me`
- `GET /api/v1/health`
- `GET, POST /api/v1/projects`
- `GET /api/v1/projects/{id}`
- `GET /api/v1/projects/{id}/archive` and `DELETE /api/v1/projects/{id}`
- `PUT /api/v1/projects/{id}/readme`
- `GET /api/v1/projects/{id}/deployment-guide`
- `PUT /api/v1/projects/{id}/portfolio`
- `POST /api/v1/projects/{id}/publish/github`
- `GET /api/v1/publishing-jobs`
- `GET /api/v1/publishing-jobs/{id}`
- `PUT /api/v1/projects/{id}/deployment`
- `GET /api/v1/portfolio/{profileSlug}` (public profile data)

Authenticated API requests use `Authorization: Bearer <accessToken>`. Health is available at `/actuator/health` too.

## Scope still to build from the full specification

This release is a functional local MVP, not every item in the 12-week specification. Existing and new GitHub repositories are supported, but GitHub publishing still requires a user-provided token. Remaining work includes GitHub OAuth/App connection; isolated build/test workers; automatic hosting-provider adapters and deployment monitoring; a Java desktop agent and resumable folder uploads; advanced portfolio customization and version history; and the administration and analytics dashboard. Uploaded code is **not executed** by the API server.
