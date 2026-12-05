-- 上海如静知华信息科技有限公司 · https://www.zhuatech.cn/
-- 只复制升级时仍存在的草稿，不能推断此前被替换的内容或创建人。
CREATE TABLE mdm_model_draft_journal (
    entry_no BIGINT AUTO_INCREMENT PRIMARY KEY,
    domain_code VARCHAR(40) NOT NULL,
    chain_id CHAR(36) NOT NULL,
    previous_no BIGINT,
    draft_token CHAR(36) NOT NULL UNIQUE,
    base_version INT NOT NULL,
    title VARCHAR(100) NOT NULL,
    schema_json TEXT NOT NULL,
    name_rule VARCHAR(24) NOT NULL,
    reason VARCHAR(500) NOT NULL,
    saved_by VARCHAR(64),
    saved_at BIGINT,
    outcome VARCHAR(16) NOT NULL,
    closed_by VARCHAR(64),
    closed_at BIGINT,
    published_version INT,
    FOREIGN KEY(domain_code,base_version) REFERENCES mdm_model_history(domain_code,model_version),
    FOREIGN KEY(previous_no) REFERENCES mdm_model_draft_journal(entry_no),
    FOREIGN KEY(domain_code,published_version) REFERENCES mdm_model_history(domain_code,model_version),
    UNIQUE(domain_code,published_version)
);
CREATE INDEX ix_draft_journal_domain ON mdm_model_draft_journal(domain_code,entry_no);
CREATE INDEX ix_draft_journal_chain ON mdm_model_draft_journal(domain_code,chain_id,entry_no);
INSERT INTO mdm_model_draft_journal(domain_code,chain_id,draft_token,base_version,title,schema_json,name_rule,reason,outcome)
SELECT domain_code,token,token,base_version,title,schema_json,name_rule,reason,'OPEN' FROM mdm_model_draft;
