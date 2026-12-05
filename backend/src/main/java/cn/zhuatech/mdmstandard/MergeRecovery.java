package cn.zhuatech.mdmstandard;

import java.util.Map;
import org.springframework.stereotype.Service;
import static cn.zhuatech.mdmstandard.MdmTypes.*;
import static cn.zhuatech.mdmstandard.MdmException.*;

/** 上海如静知华信息科技有限公司 · 从发布事务的转移凭据计算可逆操作，不修改历史快照。 */
@Service
public class MergeRecovery {
    private final MdmStore db;
    private final ModelService models;
    public MergeRecovery(MdmStore db,ModelService models) {
        this.db=db;
        this.models=models;
    }
    public record Plan(String originalChange,String kept,String restored,int keptRevision,int restoredRevision,
                       Map<String,String> keptValues,Map<String,String> restoredValues,long movedKeys) { }
    void capture(String change,Master source) {
        long count=db.count("SELECT COUNT(*) FROM mdm_crosswalk WHERE master_id=?",source.id());
        db.jdbc.update("INSERT INTO mdm_merge_evidence VALUES(?,?)",change,count);
        int inserted=db.jdbc.update("""
            INSERT INTO mdm_merge_moved_key(merge_id,source_code,external_code)
            SELECT ?,source_code,external_code FROM mdm_crosswalk WHERE master_id=?
            """,change,source.id());
        conflict(inserted==count,"无法完整记录来源映射转移凭据");
    }
    String originalId(String masterId,int revision) {
        return db.first("SELECT change_id FROM mdm_revision WHERE master_id=? AND revision=? AND lifecycle='MERGED'",
                (r,n)->r.getString(1),masterId,revision);
    }
    Plan plan(Model model,Master source) {
        conflict(source!=null && "MERGED".equals(source.status()),"只能从已合并档案申请撤销");
        String id=originalId(source.id(),source.revision());
        var merge=db.first("""
            SELECT c.business_code,c.merge_code,c.base_revision,c.merge_revision,c.model_version,e.moved_count
            FROM mdm_change c JOIN mdm_merge_evidence e ON e.merge_id=c.id
            WHERE c.id=? AND c.domain_code=? AND c.operation='MERGE' AND c.lifecycle='PUBLISHED'
            """,(r,n)->new Original(r.getString(1),r.getString(2),r.getInt(3),r.getInt(4),r.getInt(5),r.getLong(6)),id,model.code());
        conflict(merge!=null,"原合并没有完整转移凭据，不支持直接撤销");
        Master target=models.active(model.code(),merge.target());
        conflict(target!=null && target.revision()==merge.targetRevision()+1 && source.revision()==merge.sourceRevision()+1
                && target.code().equals(source.mergedInto()) && source.code().equals(merge.source()),"合并后已有新版本或后续合并，不能覆盖后续业务");
        conflict(merge.modelVersion()==model.version(),"合并后模型已修订，需人工制定拆分方案");
        conflict(db.count("SELECT COUNT(*) FROM mdm_reference WHERE target_id IN (?,?)",target.id(),source.id())==0,
                "档案存在生效入向引用，请先核对并处理引用归属");
        conflict(db.count("""
            SELECT COUNT(*) FROM mdm_change WHERE domain_code=? AND operation<>'UNMERGE'
            AND lifecycle IN ('DRAFT','SUBMITTED','REJECTED') AND (business_code IN (?,?) OR merge_code IN (?,?))
            """,model.code(),source.code(),target.code(),source.code(),target.code())==0,"档案仍有未办结申请");
        long valid=db.count("""
            SELECT COUNT(*) FROM mdm_merge_moved_key k JOIN mdm_crosswalk x
            ON x.source_code=k.source_code AND x.external_code=k.external_code
            WHERE k.merge_id=? AND x.domain_code=? AND x.master_id=?
            """,id,model.code(),target.id());
        conflict(valid==merge.count(),"来源映射与原转移凭据不符");
        var a=snapshot(target.id(),merge.targetRevision());
        var b=snapshot(source.id(),merge.sourceRevision());
        // 当前唯一值可能集中在保留方，恢复前仅允许占用者为该保留方。
        GovernanceService.enforceQuality(models.validate(model,target.code(),a,target,null));
        GovernanceService.enforceQuality(models.validate(model,source.code(),b,target,null));
        return new Plan(id,target.code(),source.code(),target.revision(),source.revision(),a,b,valid);
    }
    private Map<String,String> snapshot(String masterId,int revision) {
        var values=db.first("SELECT payload_json FROM mdm_revision WHERE master_id=? AND revision=? AND lifecycle='ACTIVE'",
                (r,n)->db.values(r.getString(1)),masterId,revision);
        conflict(values!=null,"缺少合并前的生效档案快照");
        return values;
    }
    void returnKeys(Plan plan,Master target,Master source) {
        int moved=db.jdbc.update("""
            UPDATE mdm_crosswalk SET master_id=? WHERE domain_code=? AND master_id=? AND EXISTS (
              SELECT 1 FROM mdm_merge_moved_key k WHERE k.merge_id=? AND k.source_code=mdm_crosswalk.source_code
              AND k.external_code=mdm_crosswalk.external_code)
            """,source.id(),target.domain(),target.id(),plan.originalChange());
        conflict(moved==plan.movedKeys(),"未完整恢复来源映射");
    }
    private record Original(String target,String source,int targetRevision,int sourceRevision,int modelVersion,long count) { }
}
