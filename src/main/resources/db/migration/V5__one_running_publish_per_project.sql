-- No publish survives a restart, so whatever is still marked as running was interrupted.
UPDATE publishing_jobs
SET status = 'FAILED', completed_at = now(),
    error_message = 'The server restarted before this publish finished. Start a new publish attempt.'
WHERE status = 'RUNNING';

-- Deleting a project has to find its jobs.
CREATE INDEX idx_publishing_jobs_project ON publishing_jobs(project_id);
CREATE UNIQUE INDEX uq_publishing_jobs_running ON publishing_jobs(project_id) WHERE status = 'RUNNING';
