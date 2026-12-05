package cn.zhuatech.mdmstandard;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import static cn.zhuatech.mdmstandard.AccessService.*;
import static cn.zhuatech.mdmstandard.MdmException.*;
import static cn.zhuatech.mdmstandard.MdmStore.*;
import static cn.zhuatech.mdmstandard.MdmTypes.*;

/** 上海如静知华信息科技有限公司 · 从实际生效快照找字段变更；不把整单来源误当作每个字段的来源。 */
@Service
public class FieldHistory {
    private static final int WINDOW=50;
    private static final String EVENTS="""
            SELECT r.revision,r.change_id,r.payload_json AS current_json,p.payload_json AS prior_json,r.created_at,
                   c.model_version,c.operation,c.owner_name
            FROM mdm_revision r JOIN mdm_change c ON c.id=r.change_id
            LEFT JOIN mdm_revision p ON p.master_id=r.master_id AND p.revision=r.revision-1
            WHERE r.master_id=?
            """;
    public record Event(int revision,int modelVersion,long publishedAt,String operation,String kind,String before,String after,String changeId) { }
    public record Timeline(int atRevision,String field,String value,boolean definedAtAnchor,int checkedVersions,
                           Integer nextBefore,List<Event> items) { }
    public record Evidence(String channel,String initiator,String approver,String batchSource,String batchKey,String externalCode,
                           boolean supplied,String raw,String translated,Integer ruleVersion,String decision,String winningSource,
                           SourceAuthority.Observation winningObservation,String qualityRun,String originalMerge) { }
    private record Scan(int revision,String id,String current,String prior,long time,int modelVersion,String operation,String owner) { }
    private record Batch(String source,String key,String external,Map<String,String> input) { }
    private final MdmStore db;
    private final ModelService models;
    private final GovernanceService governance;
    public FieldHistory(MdmStore db,ModelService models,GovernanceService governance) {
        this.db=db;this.models=models;this.governance=governance;
    }
    private Master master(Actor actor,String d,String c) {
        browserRole(actor);
        Master m=models.find(domain(actor,d),code(c,64));
        if(m==null) {
            throw missing("档案不存在");
        }
        return m;
    }
    private static boolean defined(Model m,String field) {
        return "NAME".equals(field)||m.fields().stream().anyMatch(f->f.code().equals(field));
    }
    private static Scan scan(java.sql.ResultSet r,int n) throws java.sql.SQLException {
        return new Scan(r.getInt(1),r.getString(2),r.getString(3),r.getString(4),r.getLong(5),r.getInt(6),r.getString(7),r.getString(8));
    }
    private Event event(Actor actor,Scan r,String field) {
        boolean gap=r.prior()==null && r.revision()!=1;
        String old=r.prior()==null?null:db.values(r.prior()).get(field);
        String next=db.values(r.current()).get(field);
        if(!gap && Objects.equals(old,next)) {
            return null;
        }
        boolean visible=canSeePublishedCase(actor,r.owner());
        return new Event(r.revision(),r.modelVersion(),r.time(),r.operation(),gap?"BASELINE_UNKNOWN":
                old==null?"SET":next==null?"CLEARED":"CHANGED",old,next,visible?r.id():null);
    }
    /** 固定业务版本，上次返回的游标为排他上界；稀疏字段允许整段没有变化。 */
    @Transactional(readOnly=true)
    public Timeline timeline(Actor actor,String d,String c,String requested,int at,Integer before) {
        Master m=master(actor,d,c);
        String field=code(requested,40);
        require(defined(models.model(m.domain()),field),"字段不属于当前数据域");
        require(at>0 && at<=m.revision() && (before==null || before>0 && before<=at),"档案版本或检查点无效");
        var anchor=db.first("""
                SELECT r.payload_json,c.model_version FROM mdm_revision r JOIN mdm_change c ON c.id=r.change_id
                WHERE r.master_id=? AND r.revision=?
                """,(r,n)->new Object[]{db.values(r.getString(1)).get(field),r.getInt(2)},m.id(),at);
        if(anchor==null) {
            throw missing("指定档案版本不存在");
        }
        int end=before==null?at:before-1;
        var scans=db.jdbc.query(EVENTS+" AND r.revision<=? ORDER BY r.revision DESC LIMIT ?",FieldHistory::scan,m.id(),end,WINDOW+1);
        var items=new ArrayList<Event>();
        int checked=Math.min(WINDOW,scans.size());
        for(Scan row:scans.subList(0,checked)) {
            var e=event(actor,row,field);
            if(e!=null) {
                items.add(e);
            }
        }
        return new Timeline(at,field,(String)anchor[0],defined(models.modelAt(m.domain(),(int)anchor[1]),field),checked,
                scans.size()>WINDOW?scans.get(WINDOW-1).revision():null,items);
    }

    /** 证据沿用原审批单权限；批次上报方、采信方、人工审批值务必区分。 */
    @Transactional(readOnly=true)
    public Evidence evidence(Actor actor,String d,String c,String requested,int revision) {
        Master m=master(actor,d,c);
        allow(actor,Role.ADMIN,Role.REVIEWER,Role.STEWARD);
        String field=code(requested,40);
        require(defined(models.model(m.domain()),field),"字段不属于当前数据域");
        var r=db.first(EVENTS+" AND r.revision=?",FieldHistory::scan,m.id(),revision);
        if(r==null) {
            throw missing("字段发布记录不存在");
        }
        Change change=governance.visibleChange(actor,r.id());
        var entry=event(actor,r,field);
        if(entry==null) {
            throw missing("该次发布没有改变此字段");
        }
        var batch=db.first("""
                SELECT b.source_code,b.batch_key,i.external_code,i.input_json FROM mdm_source_item i
                JOIN mdm_ingestion b ON i.batch_id=b.id WHERE i.change_id=?
                """,(rs,n)->new Batch(rs.getString(1),rs.getString(2),rs.getString(3),db.values(rs.getString(4))),r.id());
        String choices=db.first("SELECT evidence_json FROM mdm_choice_evidence WHERE change_id=?",(rs,n)->rs.getString(1),r.id());
        var choice=choices==null?null:db.read(choices,new TypeReference<List<ChoiceMappings.Evidence>>(){}).stream()
                .filter(v->field.equals(v.field())).findFirst().orElse(null);
        String stored=db.first("SELECT decisions_json FROM mdm_source_decision WHERE change_id=?",(rs,n)->rs.getString(1),r.id());
        var decision=stored==null?null:db.read(stored,new TypeReference<List<SourceAuthority.Decision>>(){}).stream()
                .filter(v->field.equals(v.field())).findFirst().orElse(null);
        String winner=decision==null?null:decision.winner();
        var observation=winner==null || decision.candidates()==null?null:decision.candidates().get(winner);
        String quality=db.first("""
                SELECT r.id FROM mdm_quality_fix f JOIN mdm_quality_run r ON f.run_id=r.id WHERE f.change_id=? AND r.field_code=?
                """,(rs,n)->rs.getString(1),r.id(),field);
        String original="UNMERGE".equals(r.operation())?db.first("""
                SELECT r.change_id FROM mdm_master m JOIN mdm_revision r ON r.master_id=m.id AND r.revision=? AND r.lifecycle='MERGED'
                WHERE m.domain_code=? AND m.business_code=?
                """,(rs,n)->rs.getString(1),change.mergeRevision(),m.domain(),change.mergeCode()):null;
        var raw=batch==null?null:batch.input().entrySet().stream().filter(v->v.getKey().equalsIgnoreCase(field)).findFirst().orElse(null);
        String channel=batch!=null?"IMPORT":quality!=null?"QUALITY":"MERGE".equals(r.operation())?"MERGE":"UNMERGE".equals(r.operation())?"RESTORE":"GOVERNANCE";
        return new Evidence(channel,change.owner(),change.reviewer(),batch==null?null:batch.source(),batch==null?null:batch.key(),
                batch==null?null:batch.external(),raw!=null,raw==null?null:raw.getValue(),choice==null?null:choice.standard(),
                choice==null?null:choice.ruleVersion(),decision==null?null:decision.action(),winner,observation,quality,original);
    }
}
