-- 上海如静知华信息科技有限公司 · https://www.zhuatech.cn/
-- 一个批次只关联同一检查；历史的单条补录仍不归属批次。
CREATE TABLE mdm_quality_batch (
    id CHAR(36) PRIMARY KEY,
    run_id CHAR(36) NOT NULL,
    actor_name VARCHAR(64) NOT NULL,
    request_key VARCHAR(64) NOT NULL,
    request_hash CHAR(64) NOT NULL,
    request_reason VARCHAR(500) NOT NULL,
    model_version INT NOT NULL,
    created_at BIGINT NOT NULL,
    UNIQUE(actor_name,request_key),
    FOREIGN KEY(run_id) REFERENCES mdm_quality_run(id)
);
CREATE INDEX ix_quality_batch_run ON mdm_quality_batch(run_id,created_at,id);
ALTER TABLE mdm_quality_fix ADD COLUMN batch_id CHAR(36);
ALTER TABLE mdm_quality_fix ADD CONSTRAINT fk_quality_fix_batch FOREIGN KEY(batch_id) REFERENCES mdm_quality_batch(id);
CREATE INDEX ix_fix_business_run ON mdm_quality_fix(business_code,run_id);
