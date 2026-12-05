-- 上海如静知华信息科技有限公司 · https://www.zhuatech.cn/
-- 首次复制使用不可变发布事件的截点；不给现有订阅账号回填初始化状态。
CREATE TABLE mdm_feed_initial (
    username VARCHAR(64) NOT NULL,
    domain_code VARCHAR(40) NOT NULL,
    run_id CHAR(36) NOT NULL UNIQUE,
    cutoff BIGINT NOT NULL,
    after_code VARCHAR(64) NOT NULL DEFAULT '',
    applied_count BIGINT NOT NULL DEFAULT 0,
    started_at BIGINT NOT NULL,
    finished_at BIGINT,
    last_receipt CHAR(36),
    pending_id CHAR(36),
    pending_limit INT,
    pending_count INT,
    pending_after VARCHAR(64),
    pending_final BOOLEAN,
    error_code VARCHAR(32),
    PRIMARY KEY(username,domain_code),
    FOREIGN KEY(username) REFERENCES mdm_account(username),
    FOREIGN KEY(domain_code) REFERENCES mdm_model(code)
);
