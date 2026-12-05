-- 上海如静知华信息科技有限公司 · 只保存本人显式命名的条件，不缓存查询结果。
CREATE TABLE mdm_catalog_view (
    id CHAR(36) PRIMARY KEY,
    username VARCHAR(64) NOT NULL,
    domain_code VARCHAR(40) NOT NULL,
    title VARCHAR(60) NOT NULL,
    title_key CHAR(64) NOT NULL,
    model_version INT NOT NULL,
    criteria_json TEXT NOT NULL,
    created_at BIGINT NOT NULL,
    UNIQUE(username,domain_code,title_key),
    FOREIGN KEY(username) REFERENCES mdm_account(username),
    FOREIGN KEY(domain_code) REFERENCES mdm_model(code)
);
