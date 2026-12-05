-- 上海如静知华信息科技有限公司 · 每张涉及优先级规则的导入单保留独立决策快照。
CREATE TABLE mdm_source_decision (
    change_id CHAR(36) PRIMARY KEY,
    decisions_json MEDIUMTEXT NOT NULL,
    FOREIGN KEY (change_id) REFERENCES mdm_change(id)
);
