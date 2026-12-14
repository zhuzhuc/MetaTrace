-- 净迹 MetaTrace MySQL 8 初始化脚本 (v1.0)
-- 字符集: utf8mb4, 时区: UTC 存储

CREATE DATABASE IF NOT EXISTS metatrace DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE metatrace;

CREATE TABLE IF NOT EXISTS roles (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    code VARCHAR(32) NOT NULL UNIQUE,
    name VARCHAR(64) NOT NULL,
    description VARCHAR(255) NOT NULL,
    home_route VARCHAR(64) NOT NULL,
    data_scope VARCHAR(32) NOT NULL
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS permissions (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    code VARCHAR(64) NOT NULL UNIQUE,
    name VARCHAR(64) NOT NULL,
    category VARCHAR(64) NOT NULL,
    description VARCHAR(255) NOT NULL
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS role_permissions (
    role_id BIGINT NOT NULL,
    permission_id BIGINT NOT NULL,
    PRIMARY KEY (role_id, permission_id),
    CONSTRAINT fk_rp_role FOREIGN KEY (role_id) REFERENCES roles(id),
    CONSTRAINT fk_rp_perm FOREIGN KEY (permission_id) REFERENCES permissions(id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS users (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    username VARCHAR(64) NOT NULL UNIQUE,
    display_name VARCHAR(64) NOT NULL,
    email VARCHAR(128),
    department VARCHAR(64),
    password_hash VARCHAR(100) NOT NULL,
    role_id BIGINT NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    failed_attempts INT NOT NULL DEFAULT 0,
    locked_until TIMESTAMP NULL,
    must_change_password BOOLEAN NOT NULL DEFAULT FALSE,
    temp_password_expires_at TIMESTAMP NULL,
    last_login_at TIMESTAMP NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_users_role FOREIGN KEY (role_id) REFERENCES roles(id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS sessions (
    id VARCHAR(64) PRIMARY KEY,
    user_id BIGINT NOT NULL,
    client_type VARCHAR(16) NOT NULL,
    refresh_token_hash VARCHAR(128) NOT NULL,
    previous_refresh_token_hash VARCHAR(128),
    expires_at TIMESTAMP NOT NULL,
    revoked BOOLEAN NOT NULL DEFAULT FALSE,
    revoked_at TIMESTAMP NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    last_active_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ip_address VARCHAR(64),
    user_agent VARCHAR(255),
    INDEX idx_sessions_user (user_id),
    INDEX idx_sessions_refresh (refresh_token_hash),
    CONSTRAINT fk_sessions_user FOREIGN KEY (user_id) REFERENCES users(id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS rule_versions (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    version_number INT NOT NULL UNIQUE,
    active BOOLEAN NOT NULL DEFAULT FALSE,
    published_by_user_id BIGINT,
    published_by_username VARCHAR(64) NOT NULL,
    publish_reason VARCHAR(500) NOT NULL,
    source_version_number INT NULL,
    published_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS rule_items (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    rule_version_id BIGINT NOT NULL,
    field_key VARCHAR(64) NOT NULL,
    field_label VARCHAR(64) NOT NULL,
    formats VARCHAR(128) NOT NULL,
    risk_level VARCHAR(16) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    default_clean BOOLEAN NOT NULL DEFAULT TRUE,
    sort_order INT NOT NULL DEFAULT 0,
    CONSTRAINT fk_ri_version FOREIGN KEY (rule_version_id) REFERENCES rule_versions(id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS rule_drafts (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    base_version_number INT NOT NULL,
    updated_by_user_id BIGINT,
    updated_by_username VARCHAR(64) NOT NULL,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    items_json TEXT NOT NULL
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS tasks (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    task_uuid VARCHAR(64) NOT NULL,
    user_id BIGINT NOT NULL,
    username VARCHAR(64) NOT NULL,
    user_display_name VARCHAR(64) NOT NULL,
    rule_version_number INT NOT NULL,
    client_type VARCHAR(16) NOT NULL DEFAULT 'DESKTOP',
    started_at TIMESTAMP NOT NULL,
    completed_at TIMESTAMP NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    payload_hash VARCHAR(128) NOT NULL,
    total_files INT NOT NULL DEFAULT 0,
    scanned_files INT NOT NULL DEFAULT 0,
    hit_files INT NOT NULL DEFAULT 0,
    cleaned_files INT NOT NULL DEFAULT 0,
    partial_files INT NOT NULL DEFAULT 0,
    untouched_files INT NOT NULL DEFAULT 0,
    no_hit_files INT NOT NULL DEFAULT 0,
    failed_files INT NOT NULL DEFAULT 0,
    skipped_files INT NOT NULL DEFAULT 0,
    high_risk_before INT NOT NULL DEFAULT 0,
    medium_risk_before INT NOT NULL DEFAULT 0,
    low_risk_before INT NOT NULL DEFAULT 0,
    high_risk_after INT NOT NULL DEFAULT 0,
    medium_risk_after INT NOT NULL DEFAULT 0,
    low_risk_after INT NOT NULL DEFAULT 0,
    primary_format VARCHAR(32) NOT NULL DEFAULT 'MIXED',
    primary_risk_before VARCHAR(16) NOT NULL DEFAULT 'NONE',
    primary_status VARCHAR(24) NOT NULL DEFAULT 'NO_HIT',
    UNIQUE KEY uk_tasks_user_uuid (user_id, task_uuid),
    INDEX idx_tasks_completed (completed_at),
    CONSTRAINT fk_tasks_user FOREIGN KEY (user_id) REFERENCES users(id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS task_summary (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    task_id BIGINT NOT NULL,
    file_format VARCHAR(16) NOT NULL,
    detect_status VARCHAR(24) NOT NULL,
    clean_outcome VARCHAR(24) NOT NULL,
    risk_before VARCHAR(16) NOT NULL,
    risk_after VARCHAR(16) NOT NULL,
    error_code VARCHAR(64),
    file_count INT NOT NULL,
    CONSTRAINT fk_ts_task FOREIGN KEY (task_id) REFERENCES tasks(id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS task_fields (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    task_id BIGINT NOT NULL,
    field_key VARCHAR(64) NOT NULL,
    field_label VARCHAR(64) NOT NULL,
    hit_count INT NOT NULL DEFAULT 0,
    cleaned_count INT NOT NULL DEFAULT 0,
    residual_count INT NOT NULL DEFAULT 0,
    CONSTRAINT fk_tf_task FOREIGN KEY (task_id) REFERENCES tasks(id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS audit_events (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    event_category VARCHAR(16) NOT NULL,
    actor_user_id BIGINT NULL,
    actor_username VARCHAR(64) NOT NULL,
    actor_role VARCHAR(32) NOT NULL,
    action VARCHAR(64) NOT NULL,
    target_type VARCHAR(32),
    target_id VARCHAR(128),
    outcome VARCHAR(16) NOT NULL,
    reason VARCHAR(500),
    request_id VARCHAR(64),
    ip_address VARCHAR(64),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_audit_created (created_at),
    INDEX idx_audit_category (event_category),
    INDEX idx_audit_actor (actor_username)
) ENGINE=InnoDB;
