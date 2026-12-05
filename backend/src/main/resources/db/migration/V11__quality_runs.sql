-- 上海如静知华信息科技有限公司 · https://www.zhuatech.cn/
-- 检查结果以已发布事件为快照；当前整改状态不覆盖历史观察结果。
CREATE INDEX ix_publication_quality ON mdm_publication(domain_code,business_code,event_id);
CREATE TABLE mdm_quality_run (
    id CHAR(36) PRIMARY KEY,
    domain_code VARCHAR(40) NOT NULL,
    field_code VARCHAR(40) NOT NULL,
    field_title VARCHAR(100) NOT NULL,
    required_field BOOLEAN NOT NULL,
    model_version INT NOT NULL,
    cutoff BIGINT NOT NULL,
    after_code VARCHAR(64) NOT NULL,
    run_state VARCHAR(16) NOT NULL,
    examined BIGINT NOT NULL,
    missing_count BIGINT NOT NULL,
    owner_name VARCHAR(64) NOT NULL,
    request_key VARCHAR(64) NOT NULL,
    started_at BIGINT NOT NULL,
    finished_at BIGINT,
    UNIQUE (owner_name,request_key),
    FOREIGN KEY(domain_code) REFERENCES mdm_model(code)
);
CREATE INDEX ix_quality_run_history ON mdm_quality_run(domain_code,started_at,id);
CREATE INDEX ix_quality_run_active ON mdm_quality_run(domain_code,field_code,run_state);
CREATE TABLE mdm_quality_gap (
    run_id CHAR(36) NOT NULL,
    business_code VARCHAR(64) NOT NULL,
    display_name VARCHAR(200) NOT NULL,
    revision INT NOT NULL,
    PRIMARY KEY(run_id,business_code),
    FOREIGN KEY(run_id) REFERENCES mdm_quality_run(id)
);
