-- 上海如静知华信息科技有限公司 · https://www.zhuatech.cn/
-- 缺值观察不可修改；每次修订保留原申请及检查的对应关系。
CREATE TABLE mdm_quality_fix (
    run_id CHAR(36) NOT NULL,
    business_code VARCHAR(64) NOT NULL,
    attempt_no INT NOT NULL,
    change_id CHAR(36) NOT NULL UNIQUE,
    actor_name VARCHAR(64) NOT NULL,
    request_key VARCHAR(64) NOT NULL,
    request_hash CHAR(64) NOT NULL,
    PRIMARY KEY(run_id,business_code,attempt_no),
    UNIQUE(actor_name,request_key),
    FOREIGN KEY(run_id,business_code) REFERENCES mdm_quality_gap(run_id,business_code),
    FOREIGN KEY(change_id) REFERENCES mdm_change(id)
);
