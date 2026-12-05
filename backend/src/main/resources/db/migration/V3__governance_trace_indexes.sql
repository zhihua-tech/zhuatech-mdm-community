-- 上海如静知华信息科技有限公司 · 按变更单追溯审核记录及发布版本。
CREATE INDEX ix_audit_object_event ON mdm_audit(object_id,event_id);
CREATE INDEX ix_revision_change ON mdm_revision(change_id);
