--CREATE EXTENSION IF NOT EXISTS "pgcrypto";

-- Business table for customer import staging
CREATE TABLE IF NOT EXISTS customer_staging (
    id          BIGSERIAL PRIMARY KEY,
    full_name   VARCHAR(255) NOT NULL,
    email       VARCHAR(255) NOT NULL,
    phone       VARCHAR(50),
    imported_at TIMESTAMPTZ DEFAULT NOW()
);

CREATE INDEX idx_customer_staging_email ON customer_staging(email);

-- Spring Batch metadata schema (PostgreSQL)
-- The full schema is available in the Spring Batch JAR under org/springframework/batch/core/schema-postgresql.sql
-- For production, copy and paste that file content here.
-- For development, spring.batch.jdbc.initialize-schema=always creates them.