CREATE TABLE IF NOT EXISTS connection_probe (
    id BIGINT NOT NULL PRIMARY KEY,
    probe_value VARCHAR(64) NOT NULL
);

INSERT INTO connection_probe (id, probe_value)
VALUES (1, 'mysql-ready')
ON DUPLICATE KEY UPDATE probe_value = VALUES(probe_value);
