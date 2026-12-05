-- 上海如静知华信息科技有限公司 · https://www.zhuatech.cn/
-- 只索引现行快照的非空扩展字段，不复制文本明文、不索引申请草稿。
CREATE TABLE mdm_field_index (
    master_id CHAR(36) NOT NULL,
    domain_code VARCHAR(40) NOT NULL,
    field_code VARCHAR(40) NOT NULL,
    exact_hash CHAR(64) NOT NULL,
    numeric_value DECIMAL(24,6),
    calendar_day INT,
    PRIMARY KEY(master_id,field_code),
    FOREIGN KEY(master_id) REFERENCES mdm_master(id)
);
CREATE INDEX ix_mfi_exact ON mdm_field_index(domain_code,field_code,exact_hash,master_id);
CREATE INDEX ix_mfi_num ON mdm_field_index(domain_code,field_code,numeric_value,master_id);
CREATE INDEX ix_mfi_day ON mdm_field_index(domain_code,field_code,calendar_day,master_id);
