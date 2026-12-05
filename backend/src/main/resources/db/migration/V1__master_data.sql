-- 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
CREATE TABLE mdm_write_gate (id INT PRIMARY KEY);
INSERT INTO mdm_write_gate VALUES (1);

CREATE TABLE mdm_source (
    code VARCHAR(40) PRIMARY KEY,
    title VARCHAR(100) NOT NULL
);
CREATE TABLE mdm_account (
    username VARCHAR(64) PRIMARY KEY,
    password_hash VARCHAR(100) NOT NULL,
    role_code VARCHAR(20) NOT NULL,
    domain_scope VARCHAR(40),
    source_scope VARCHAR(40),
    enabled BOOLEAN NOT NULL
);
CREATE TABLE mdm_session (
    token_hash CHAR(64) PRIMARY KEY,
    username VARCHAR(64) NOT NULL,
    expires_at BIGINT NOT NULL,
    FOREIGN KEY (username) REFERENCES mdm_account(username)
);
CREATE INDEX ix_session_expiry ON mdm_session(expires_at);

CREATE TABLE mdm_model (
    code VARCHAR(40) PRIMARY KEY,
    title VARCHAR(100) NOT NULL,
    schema_json TEXT NOT NULL
);
CREATE TABLE mdm_master (
    id CHAR(36) PRIMARY KEY,
    domain_code VARCHAR(40) NOT NULL,
    business_code VARCHAR(64) NOT NULL,
    display_name VARCHAR(200) NOT NULL,
    normalized_name VARCHAR(200) NOT NULL,
    lifecycle VARCHAR(16) NOT NULL,
    revision INT NOT NULL,
    payload_json TEXT NOT NULL,
    merged_into CHAR(36),
    updated_at BIGINT NOT NULL,
    UNIQUE(domain_code, business_code),
    FOREIGN KEY (domain_code) REFERENCES mdm_model(code)
);
CREATE INDEX ix_master_list ON mdm_master(domain_code,lifecycle,updated_at,id);
CREATE INDEX ix_master_match ON mdm_master(domain_code,normalized_name,lifecycle);

CREATE TABLE mdm_change (
    id CHAR(36) PRIMARY KEY,
    domain_code VARCHAR(40) NOT NULL,
    business_code VARCHAR(64) NOT NULL,
    operation VARCHAR(16) NOT NULL,
    lifecycle VARCHAR(16) NOT NULL,
    proposed_json TEXT NOT NULL,
    base_revision INT NOT NULL,
    merge_code VARCHAR(64),
    merge_revision INT,
    request_reason VARCHAR(500) NOT NULL,
    owner_name VARCHAR(64) NOT NULL,
    reviewer_name VARCHAR(64),
    review_note VARCHAR(500),
    revision INT NOT NULL,
    updated_at BIGINT NOT NULL,
    FOREIGN KEY (domain_code) REFERENCES mdm_model(code)
);
CREATE INDEX ix_change_worklist ON mdm_change(domain_code,lifecycle,updated_at,id);

CREATE TABLE mdm_revision (
    master_id CHAR(36) NOT NULL,
    revision INT NOT NULL,
    change_id CHAR(36) NOT NULL,
    lifecycle VARCHAR(16) NOT NULL,
    payload_json TEXT NOT NULL,
    created_at BIGINT NOT NULL,
    PRIMARY KEY(master_id,revision),
    FOREIGN KEY (master_id) REFERENCES mdm_master(id),
    FOREIGN KEY (change_id) REFERENCES mdm_change(id)
);
CREATE TABLE mdm_unique_value (
    domain_code VARCHAR(40) NOT NULL,
    field_code VARCHAR(40) NOT NULL,
    value_hash CHAR(64) NOT NULL,
    master_id CHAR(36) NOT NULL,
    PRIMARY KEY(domain_code,field_code,value_hash),
    FOREIGN KEY (master_id) REFERENCES mdm_master(id)
);
CREATE INDEX ix_unique_master ON mdm_unique_value(master_id);
CREATE TABLE mdm_reference (
    master_id CHAR(36) NOT NULL,
    field_code VARCHAR(40) NOT NULL,
    target_id CHAR(36) NOT NULL,
    PRIMARY KEY(master_id,field_code),
    FOREIGN KEY (master_id) REFERENCES mdm_master(id),
    FOREIGN KEY (target_id) REFERENCES mdm_master(id)
);
CREATE INDEX ix_reference_target ON mdm_reference(target_id);

CREATE TABLE mdm_ingestion (
    id CHAR(36) PRIMARY KEY,
    source_code VARCHAR(40) NOT NULL,
    domain_code VARCHAR(40) NOT NULL,
    batch_key VARCHAR(64) NOT NULL,
    request_hash CHAR(64) NOT NULL,
    created_at BIGINT NOT NULL,
    UNIQUE(source_code,domain_code,batch_key),
    FOREIGN KEY (source_code) REFERENCES mdm_source(code),
    FOREIGN KEY (domain_code) REFERENCES mdm_model(code)
);
CREATE TABLE mdm_source_item (
    batch_id CHAR(36) NOT NULL,
    external_code VARCHAR(64) NOT NULL,
    input_json TEXT NOT NULL,
    change_id CHAR(36) NOT NULL,
    PRIMARY KEY(batch_id,external_code),
    FOREIGN KEY (batch_id) REFERENCES mdm_ingestion(id),
    FOREIGN KEY (change_id) REFERENCES mdm_change(id)
);
CREATE INDEX ix_source_item_change ON mdm_source_item(change_id);
CREATE TABLE mdm_crosswalk (
    source_code VARCHAR(40) NOT NULL,
    domain_code VARCHAR(40) NOT NULL,
    external_code VARCHAR(64) NOT NULL,
    master_id CHAR(36) NOT NULL,
    PRIMARY KEY(source_code,domain_code,external_code),
    FOREIGN KEY (source_code) REFERENCES mdm_source(code),
    FOREIGN KEY (domain_code) REFERENCES mdm_model(code),
    FOREIGN KEY (master_id) REFERENCES mdm_master(id)
);
CREATE INDEX ix_crosswalk_master ON mdm_crosswalk(master_id);
CREATE TABLE mdm_publication (
    event_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    domain_code VARCHAR(40) NOT NULL,
    business_code VARCHAR(64) NOT NULL,
    revision INT NOT NULL,
    lifecycle VARCHAR(16) NOT NULL,
    payload_json TEXT NOT NULL,
    merged_into CHAR(36),
    created_at BIGINT NOT NULL
);
CREATE INDEX ix_publication_cursor ON mdm_publication(domain_code,event_id);
CREATE TABLE mdm_audit (
    event_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(64) NOT NULL,
    action_code VARCHAR(32) NOT NULL,
    object_id VARCHAR(100) NOT NULL,
    detail VARCHAR(500) NOT NULL,
    created_at BIGINT NOT NULL
);
