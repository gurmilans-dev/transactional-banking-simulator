-- Identity: users, roles and sessions (domain model §4.1, ADR-0008).

CREATE TABLE identity.app_user (
    id                  uuid          PRIMARY KEY,
    email               varchar(254)  NOT NULL,
    password_hash       varchar(255)  NOT NULL,
    full_name           varchar(120)  NOT NULL,
    status              varchar(16)   NOT NULL,
    failed_login_count  integer       NOT NULL DEFAULT 0,
    locked_until        timestamptz,
    security_version    bigint        NOT NULL DEFAULT 0,
    created_at          timestamptz   NOT NULL,
    updated_at          timestamptz   NOT NULL,

    CONSTRAINT app_user_status_check CHECK (status IN ('ACTIVE', 'DISABLED')),
    CONSTRAINT app_user_email_lowercase CHECK (email = lower(email)),
    CONSTRAINT app_user_failed_login_count_check CHECK (failed_login_count >= 0),
    CONSTRAINT app_user_password_hash_format CHECK (password_hash LIKE '{argon2}%')
);

-- INV-14: unique without distinction of case (RC-09: the violation becomes EMAIL_ALREADY_REGISTERED).
CREATE UNIQUE INDEX app_user_email_key ON identity.app_user (lower(email));

CREATE TABLE identity.user_role (
    user_id  uuid         NOT NULL,
    role     varchar(16)  NOT NULL,

    CONSTRAINT user_role_pkey PRIMARY KEY (user_id, role),
    CONSTRAINT user_role_user_fk FOREIGN KEY (user_id) REFERENCES identity.app_user (id),
    CONSTRAINT user_role_role_check CHECK (role IN ('CUSTOMER', 'OPERATOR', 'ADMIN'))
);

-- A session: born at login, valid while its version equals the user's (domain model §4.1).
CREATE TABLE identity.refresh_token_family (
    id                uuid         PRIMARY KEY,
    user_id           uuid         NOT NULL,
    security_version  bigint       NOT NULL,
    created_at        timestamptz  NOT NULL,
    expires_at        timestamptz  NOT NULL,
    revoked_at        timestamptz,
    revoked_reason    varchar(32),

    CONSTRAINT refresh_token_family_user_fk FOREIGN KEY (user_id) REFERENCES identity.app_user (id),
    CONSTRAINT refresh_token_family_reason_check CHECK (revoked_reason IN ('LOGOUT', 'REUSE_DETECTED', 'ADMIN')),
    CONSTRAINT refresh_token_family_revocation CHECK ((revoked_at IS NULL) = (revoked_reason IS NULL))
);

CREATE INDEX refresh_token_family_user_id_idx ON identity.refresh_token_family (user_id);

-- One link of the chain of a family. Only the SHA-256 of the random value is stored.
CREATE TABLE identity.refresh_token (
    id           uuid         PRIMARY KEY,
    family_id    uuid         NOT NULL,
    token_hash   char(64)     NOT NULL,
    issued_at    timestamptz  NOT NULL,
    expires_at   timestamptz  NOT NULL,
    consumed_at  timestamptz,

    CONSTRAINT refresh_token_hash_key UNIQUE (token_hash),
    CONSTRAINT refresh_token_family_fk FOREIGN KEY (family_id) REFERENCES identity.refresh_token_family (id)
);

CREATE INDEX refresh_token_family_id_idx ON identity.refresh_token (family_id);

-- Privileges of the application. Column privileges: identifiers, email and creation time never
-- change. SELECT ... FOR SHARE needs UPDATE on at least one column, which these grants give.
GRANT SELECT, INSERT ON identity.app_user TO bankingsim_app;
GRANT UPDATE (password_hash, full_name, status, failed_login_count, locked_until, security_version, updated_at)
    ON identity.app_user TO bankingsim_app;

GRANT SELECT, INSERT, DELETE ON identity.user_role TO bankingsim_app;

GRANT SELECT, INSERT ON identity.refresh_token_family TO bankingsim_app;
GRANT UPDATE (revoked_at, revoked_reason) ON identity.refresh_token_family TO bankingsim_app;

GRANT SELECT, INSERT ON identity.refresh_token TO bankingsim_app;
GRANT UPDATE (consumed_at) ON identity.refresh_token TO bankingsim_app;
