-- 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
-- 旧版本只允许创建模型，因此历史申请及发布事件可以确定归属模型 V1。
ALTER TABLE mdm_model ADD COLUMN model_version INT NOT NULL DEFAULT 1;
ALTER TABLE mdm_change ADD COLUMN model_version INT NOT NULL DEFAULT 1;
ALTER TABLE mdm_publication ADD COLUMN model_version INT NOT NULL DEFAULT 1;
CREATE TABLE mdm_model_history (
    domain_code VARCHAR(40) NOT NULL, model_version INT NOT NULL, title VARCHAR(100) NOT NULL,
    schema_json TEXT NOT NULL, publisher VARCHAR(64), reason VARCHAR(500) NOT NULL, published_at BIGINT,
    PRIMARY KEY(domain_code,model_version), FOREIGN KEY(domain_code) REFERENCES mdm_model(code)
);
INSERT INTO mdm_model_history(domain_code,model_version,title,schema_json,reason)
SELECT code,1,title,schema_json,'升级前的生效定义' FROM mdm_model;
CREATE TABLE mdm_model_draft (
    domain_code VARCHAR(40) PRIMARY KEY, base_version INT NOT NULL, token CHAR(36) NOT NULL,
    title VARCHAR(100) NOT NULL, schema_json TEXT NOT NULL, reason VARCHAR(500) NOT NULL,
    FOREIGN KEY(domain_code) REFERENCES mdm_model(code)
);
