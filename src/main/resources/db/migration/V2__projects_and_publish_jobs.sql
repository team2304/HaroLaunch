CREATE TABLE projects (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name VARCHAR(120) NOT NULL,
    description VARCHAR(1000),
    original_filename VARCHAR(255) NOT NULL,
    archive_path VARCHAR(1000) NOT NULL,
    analysis_json TEXT NOT NULL,
    readme_content TEXT NOT NULL,
    repository_url VARCHAR(500),
    deployment_url VARCHAR(500),
    portfolio_public BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_projects_owner_created ON projects(owner_id, created_at DESC);

CREATE TABLE publishing_jobs (
    id UUID PRIMARY KEY,
    project_id UUID NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
    owner_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    status VARCHAR(20) NOT NULL CHECK (status IN ('RUNNING', 'SUCCEEDED', 'FAILED')),
    repository_url VARCHAR(500),
    error_message TEXT,
    created_at TIMESTAMPTZ NOT NULL,
    completed_at TIMESTAMPTZ
);
CREATE INDEX idx_publishing_jobs_owner_created ON publishing_jobs(owner_id, created_at DESC);
