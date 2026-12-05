-- 上海如静知华信息科技有限公司 · 不推测升级前合并的外部编码归属。
CREATE TABLE mdm_merge_evidence (
    merge_id CHAR(36) PRIMARY KEY, moved_count BIGINT NOT NULL,
    FOREIGN KEY (merge_id) REFERENCES mdm_change(id)
);
CREATE TABLE mdm_merge_moved_key (
    merge_id CHAR(36) NOT NULL, source_code VARCHAR(40) NOT NULL, external_code VARCHAR(64) NOT NULL,
    PRIMARY KEY (merge_id,source_code,external_code),
    FOREIGN KEY (merge_id) REFERENCES mdm_merge_evidence(merge_id)
);
