CREATE TABLE probe_task (
    id UUID PRIMARY KEY,
    status VARCHAR(16) NOT NULL CHECK (status IN ('pending', 'running', 'completed', 'failed')),
    timeout_ms INTEGER NOT NULL CHECK (timeout_ms BETWEEN 100 AND 10000),
    total_count INTEGER NOT NULL CHECK (total_count BETWEEN 1 AND 100),
    recovery_count INTEGER NOT NULL DEFAULT 0 CHECK (recovery_count >= 0),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    started_at TIMESTAMP WITH TIME ZONE,
    finished_at TIMESTAMP WITH TIME ZONE,
    error_code VARCHAR(64),
    error_message VARCHAR(255),
    CHECK ((status IN ('completed', 'failed')) = (finished_at IS NOT NULL))
);

CREATE TABLE probe_target (
    id UUID PRIMARY KEY,
    task_id UUID NOT NULL REFERENCES probe_task(id) ON DELETE CASCADE,
    position INTEGER NOT NULL CHECK (position >= 0),
    host VARCHAR(253) NOT NULL,
    port INTEGER NOT NULL CHECK (port BETWEEN 1 AND 65535),
    status VARCHAR(16) NOT NULL CHECK (status IN ('pending', 'running', 'completed')),
    outcome VARCHAR(32) CHECK (outcome IN ('reachable', 'connect_error', 'timeout', 'dns_error', 'network_error', 'internal_error')),
    connected_ip VARCHAR(64),
    duration_ms DOUBLE PRECISION CHECK (duration_ms >= 0),
    connect_ms DOUBLE PRECISION CHECK (connect_ms >= 0),
    error_code VARCHAR(64),
    error_message VARCHAR(255),
    started_at TIMESTAMP WITH TIME ZONE,
    finished_at TIMESTAMP WITH TIME ZONE,
    UNIQUE (task_id, position),
    CHECK ((status = 'completed' AND outcome IS NOT NULL AND finished_at IS NOT NULL AND duration_ms IS NOT NULL)
        OR (status <> 'completed' AND outcome IS NULL AND finished_at IS NULL AND duration_ms IS NULL
            AND connect_ms IS NULL AND connected_ip IS NULL AND error_code IS NULL AND error_message IS NULL)),
    CHECK (outcome <> 'reachable' OR (connected_ip IS NOT NULL AND connect_ms IS NOT NULL AND error_code IS NULL))
);

CREATE INDEX idx_task_created ON probe_task(created_at, id);
CREATE INDEX idx_target_pending ON probe_target(status, task_id, position);
