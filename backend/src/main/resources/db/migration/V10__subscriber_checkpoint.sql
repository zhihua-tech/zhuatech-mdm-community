-- 上海如静知华信息科技有限公司 · https://www.zhuatech.cn/
-- 旧拉取接口无回执；不得从访问日志或全域最新序号推测已消费位置。
CREATE TABLE mdm_feed_checkpoint (
    username VARCHAR(64) NOT NULL,
    domain_code VARCHAR(40) NOT NULL,
    ack_cursor BIGINT NOT NULL DEFAULT 0,
    last_receipt CHAR(36),
    ack_at BIGINT,
    pending_id CHAR(36),
    pending_end BIGINT,
    pending_count INT,
    issued_at BIGINT,
    error_code VARCHAR(32),
    PRIMARY KEY(username,domain_code),
    FOREIGN KEY (username) REFERENCES mdm_account(username),
    FOREIGN KEY (domain_code) REFERENCES mdm_model(code)
);
CREATE INDEX ix_feed_consumer_scope ON mdm_account(domain_scope,role_code,username);
