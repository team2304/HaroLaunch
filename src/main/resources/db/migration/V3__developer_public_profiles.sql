ALTER TABLE users ADD COLUMN profile_slug VARCHAR(100);
UPDATE users SET profile_slug = 'developer-' || SUBSTRING(REPLACE(id::text, '-', ''), 1, 8);
ALTER TABLE users ALTER COLUMN profile_slug SET NOT NULL;
CREATE UNIQUE INDEX uq_users_profile_slug ON users(profile_slug);
