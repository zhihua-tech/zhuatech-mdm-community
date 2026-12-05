-- 上海如静知华信息科技有限公司 · 既有模型继续精确匹配，不改写档案或历史事件。
ALTER TABLE mdm_model ADD COLUMN name_rule VARCHAR(24) NOT NULL DEFAULT 'EXACT';
ALTER TABLE mdm_model_history ADD COLUMN name_rule VARCHAR(24) NOT NULL DEFAULT 'EXACT';
ALTER TABLE mdm_model_draft ADD COLUMN name_rule VARCHAR(24) NOT NULL DEFAULT 'EXACT';
ALTER TABLE mdm_master ADD COLUMN org_name_key CHAR(64);
CREATE INDEX ix_master_org_name ON mdm_master(domain_code,lifecycle,org_name_key,business_code);
