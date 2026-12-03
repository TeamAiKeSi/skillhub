-- Run once on the disposable local-profile database, after Flyway and local user setup.
BEGIN;
INSERT INTO skill (namespace_id, slug, display_name, summary, owner_id, visibility)
SELECT id, 'oauth-fixture', 'OAuth fixture', 'Version return test', 'local-admin', 'PUBLIC'
FROM namespace WHERE slug = 'global' RETURNING id AS skill_id \gset
INSERT INTO skill_version (skill_id, version, status, published_at, created_by)
VALUES (:skill_id, '1.0.0', 'PUBLISHED', now(), 'local-admin'),
       (:skill_id, '2.0.0', 'PUBLISHED', now(), 'local-admin');
UPDATE skill SET latest_version_id = (SELECT id FROM skill_version WHERE skill_id = :skill_id AND version = '2.0.0')
WHERE id = :skill_id;
INSERT INTO namespace (slug, display_name, type, created_by)
VALUES ('oauth-fixture-team', 'Fixture Team', 'TEAM', 'local-admin');
INSERT INTO skill (namespace_id, slug, display_name, owner_id, visibility)
SELECT id, 'oauth-fixture-private', 'Space-only OAuth fixture', 'local-admin', 'NAMESPACE_ONLY'
FROM namespace WHERE slug = 'oauth-fixture-team' RETURNING id AS restricted_id \gset
INSERT INTO skill_version (skill_id, version, status, published_at, created_by)
VALUES (:restricted_id, '1.0.0', 'PUBLISHED', now(), 'local-admin') RETURNING id AS version_id \gset
UPDATE skill SET latest_version_id = :version_id WHERE id = :restricted_id;
COMMIT;
