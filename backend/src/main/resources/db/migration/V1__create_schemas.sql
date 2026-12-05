-- V1: one schema per module that owns data (architecture §5.1 and §8.2).
--
-- Flyway runs this script as bankingsim_owner, which therefore owns every schema: only the owner
-- may create, alter or drop objects in it. The modules shared and simulation own no data and
-- have no schema. Object names are always schema-qualified: while migrating, the search_path
-- starts with the "flyway" schema, where an unqualified table would silently end up.

CREATE SCHEMA platform      AUTHORIZATION bankingsim_owner;
CREATE SCHEMA identity      AUTHORIZATION bankingsim_owner;
CREATE SCHEMA ledger        AUTHORIZATION bankingsim_owner;
CREATE SCHEMA analytics     AUTHORIZATION bankingsim_owner;
CREATE SCHEMA notifications AUTHORIZATION bankingsim_owner;
CREATE SCHEMA audit         AUTHORIZATION bankingsim_owner;

-- USAGE lets bankingsim_app look up objects in these schemas: it gives no access to the objects
-- themselves and no right to create anything. Each later migration grants explicitly, only where
-- needed, the privileges on the objects it creates (SELECT, INSERT, ... on tables, columns,
-- sequences). There is no ALTER DEFAULT PRIVILEGES: every grant is visible in the migration.
GRANT USAGE ON SCHEMA platform, identity, ledger, analytics, notifications, audit TO bankingsim_app;
