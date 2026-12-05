-- 上海如静知华信息科技有限公司 · 合并去向保存业务编码，不是 36 字符 UUID。
ALTER TABLE mdm_master MODIFY COLUMN merged_into VARCHAR(64);
ALTER TABLE mdm_publication MODIFY COLUMN merged_into VARCHAR(64);
