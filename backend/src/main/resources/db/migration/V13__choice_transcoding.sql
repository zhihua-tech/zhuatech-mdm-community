-- 上海如静知华信息科技有限公司 · https://www.zhuatech.cn/
CREATE TABLE mdm_choice_rule (
    domain_code VARCHAR(40) NOT NULL,
    source_code VARCHAR(40) NOT NULL,
    rule_version INT NOT NULL,
    field_code VARCHAR(40) NOT NULL,
    external_code VARCHAR(64) NOT NULL,
    canonical_value VARCHAR(200) NOT NULL,
    enabled BOOLEAN NOT NULL,
    owner_name VARCHAR(64) NOT NULL,
    changed_at BIGINT NOT NULL,
    reason VARCHAR(500) NOT NULL,
    PRIMARY KEY(domain_code,source_code,rule_version),
    FOREIGN KEY(domain_code) REFERENCES mdm_model(code),
    FOREIGN KEY(source_code) REFERENCES mdm_source(code)
);
CREATE INDEX ix_choice_rule_latest ON mdm_choice_rule(domain_code,source_code,field_code,external_code,rule_version);
CREATE TABLE mdm_choice_evidence (
    change_id CHAR(36) PRIMARY KEY,
    resolved_json TEXT NOT NULL,
    evidence_json TEXT NOT NULL,
    FOREIGN KEY(change_id) REFERENCES mdm_change(id)
);
