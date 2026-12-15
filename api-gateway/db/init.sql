CREATE TABLE IF NOT EXISTS rate_limit_plans (
    id SERIAL PRIMARY KEY,
    name VARCHAR(100) UNIQUE NOT NULL,
    max_requests INT NOT NULL,
    window_seconds INT NOT NULL
);

CREATE TABLE IF NOT EXISTS api_clients (
    id SERIAL PRIMARY KEY,
    plan_id INT NOT NULL REFERENCES rate_limit_plans(id),
    api_key VARCHAR(255) UNIQUE NOT NULL
);

CREATE TABLE IF NOT EXISTS request_logs (
    id SERIAL PRIMARY KEY,
    client_id INT REFERENCES api_clients(id) ON DELETE SET NULL,
    endpoint VARCHAR(255) NOT NULL,
    status_code INT NOT NULL,
    cache_status VARCHAR(16) NOT NULL,
    latency_ms INT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_request_logs_created_at ON request_logs (created_at DESC);
CREATE INDEX IF NOT EXISTS idx_request_logs_client_id ON request_logs (client_id);

INSERT INTO rate_limit_plans (name, max_requests, window_seconds) VALUES
    ('Plan Free', 5, 60),
    ('Plan Pro', 20, 60)
ON CONFLICT (name) DO NOTHING;

INSERT INTO api_clients (plan_id, api_key) VALUES
    ((SELECT id FROM rate_limit_plans WHERE name = 'Plan Free'), 'clave-free-123'),
    ((SELECT id FROM rate_limit_plans WHERE name = 'Plan Pro'), 'clave-pro-456')
ON CONFLICT (api_key) DO NOTHING;