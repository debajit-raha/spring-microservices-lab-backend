CREATE TABLE cron_config (
    id              BIGSERIAL PRIMARY KEY,
    task_name       VARCHAR(100) NOT NULL UNIQUE,
    cron_expression VARCHAR(100) NOT NULL,
    enabled         BOOLEAN      NOT NULL DEFAULT TRUE,
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

-- Seed row for the existing scheduled task
INSERT INTO cron_config (task_name, cron_expression, enabled)
VALUES ('cancelStaleOrders', '0 0 2 * * ?', TRUE);