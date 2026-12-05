-- 上海如静知华信息科技有限公司 · 人工核对只约束指定的一对档案及其版本。
CREATE TABLE mdm_match_exclusion (
    id CHAR(36) PRIMARY KEY, domain_code VARCHAR(40) NOT NULL,
    a_code VARCHAR(64) NOT NULL, b_code VARCHAR(64) NOT NULL,
    a_revision INT NOT NULL, b_revision INT NOT NULL,
    reason VARCHAR(500) NOT NULL, decided_by VARCHAR(64) NOT NULL, decided_at BIGINT NOT NULL,
    reset_by VARCHAR(64), reset_at BIGINT, reset_reason VARCHAR(500),
    FOREIGN KEY (domain_code,a_code) REFERENCES mdm_master(domain_code,business_code),
    FOREIGN KEY (domain_code,b_code) REFERENCES mdm_master(domain_code,business_code)
);
CREATE INDEX ix_exclusion_pair ON mdm_match_exclusion(domain_code,a_code,b_code,a_revision,b_revision,reset_at);
CREATE INDEX ix_exclusion_history ON mdm_match_exclusion(domain_code,decided_at,id);
