CREATE SCHEMA IF NOT EXISTS tenant_alpha;
CREATE TABLE IF NOT EXISTS tenant_alpha.records (
    id BIGINT PRIMARY KEY,
    record_value VARCHAR(512) NOT NULL
);

CREATE SCHEMA IF NOT EXISTS tenant_beta;
CREATE TABLE IF NOT EXISTS tenant_beta.records (
    id BIGINT PRIMARY KEY,
    record_value VARCHAR(512) NOT NULL
);
