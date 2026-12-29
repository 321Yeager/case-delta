CREATE TABLE IF NOT EXISTS source_bundle (
    id VARCHAR(40) PRIMARY KEY,
    title VARCHAR(120) NOT NULL,
    payload LONGTEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS experiment_run (
    id VARCHAR(40) PRIMARY KEY,
    source_id VARCHAR(40) NOT NULL,
    mode VARCHAR(1) NOT NULL,
    state VARCHAR(16) NOT NULL,
    created_at VARCHAR(40) NOT NULL,
    added INT NOT NULL,
    covered INT,
    total INT,
    payload LONGTEXT NOT NULL,
    CONSTRAINT fk_dataset FOREIGN KEY (source_id) REFERENCES source_bundle(id)
);

CREATE TABLE IF NOT EXISTS case_review (
    run_id VARCHAR(40) PRIMARY KEY,
    payload LONGTEXT NOT NULL,
    CONSTRAINT fk_experiment FOREIGN KEY (run_id) REFERENCES experiment_run(id)
);
