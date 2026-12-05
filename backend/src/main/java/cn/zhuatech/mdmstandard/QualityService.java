package cn.zhuatech.mdmstandard;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static cn.zhuatech.mdmstandard.AccessService.*;
import static cn.zhuatech.mdmstandard.MdmException.*;
import static cn.zhuatech.mdmstandard.MdmStore.*;
import static cn.zhuatech.mdmstandard.MdmTypes.*;

/** 上海如静知华信息科技有限公司 · 基于已发布快照的数据完整性检查。 */
@Service
public class QualityService {
    private static final int WINDOW=100;
    public record Start(String field,int modelVersion,String requestKey) { }
    public record Step(String after) { }
    public record Run(String id,String domain,String field,String fieldTitle,boolean required,int modelVersion,
                      long cutoff,String after,String state,long examined,long missing,String owner,long startedAt,Long finishedAt) { }
    public record Gap(String code,String name,int revision,String currentStatus,int currentRevision,
                      String changeId,String changeState,String handler,int attempts,boolean repairable) { }
    public record Repair(String value,int revision,int modelVersion,String reason,String requestKey) { }
    public record Attempt(int number,String changeId,String state,String handler,int baseRevision,long updatedAt) { }
    private record Snapshot(String code,String state,int revision,String json) { }
    private final MdmStore db;
    private final ModelService models;
    private final GovernanceService governance;
    public QualityService(MdmStore db,ModelService models,GovernanceService governance) {
        this.db=db;
        this.models=models;
        this.governance=governance;
    }
    private Run map(ResultSet r,int n) throws SQLException {
        return new Run(r.getString("id"),r.getString("domain_code"),r.getString("field_code"),r.getString("field_title"),
                r.getBoolean("required_field"),r.getInt("model_version"),r.getLong("cutoff"),r.getString("after_code"),
                r.getString("run_state"),r.getLong("examined"),r.getLong("missing_count"),r.getString("owner_name"),
                r.getLong("started_at"),r.getObject("finished_at",Long.class));
    }
    private String scope(Actor a,String requested,boolean write) {
        if(write) {
            allow(a,Role.ADMIN,Role.STEWARD);
        } else {
            allow(a,Role.ADMIN,Role.STEWARD,Role.REVIEWER);
        }
        return domain(a,requested);
    }
    private Run run(String scope,String id,boolean lock) {
        var result=db.first("SELECT * FROM mdm_quality_run WHERE domain_code=? AND id=?"+(lock?" FOR UPDATE":""),
                this::map,scope,id);
        if(result==null) {
            throw missing("检查不存在或不可见");
        }
        return result;
    }

    /** 在短事务内冻结模型版本和发布水位；后续扫描不占用业务发布锁。 */
    @Transactional(rollbackFor=Exception.class)
    public Run start(Actor a,String requested,Start input) {
        String scope=scope(a,requested,true);
        require(input!=null,"缺少检查条件");
        String field=code(input.field(),40),key=code(input.requestKey(),64);
        db.lockWrites();
        Run prior=db.first("SELECT * FROM mdm_quality_run WHERE owner_name=? AND request_key=?",this::map,a.username(),key);
        if(prior!=null) {
            conflict(prior.domain().equals(scope) && prior.field().equals(field) && prior.modelVersion()==input.modelVersion(),"检查请求号已用于其他条件");
            return prior;
        }
        Model model=models.model(scope);
        conflict(model.version()==input.modelVersion(),"模型版本已变化，请刷新后重新选择字段");
        Field selected=model.fields().stream().filter(f->f.code().equals(field)).findFirst().orElse(null);
        require(selected!=null,"请选择当前模型中的扩展字段");
        conflict(db.count("SELECT COUNT(*) FROM mdm_quality_run WHERE domain_code=? AND field_code=? AND run_state='RUNNING'",scope,field)==0,
                "本字段已有未完成检查，请从历史清单继续或终止");
        long cutoff=db.count("SELECT COALESCE(MAX(event_id),0) FROM mdm_publication WHERE domain_code=?",scope);
        String id=id();
        db.jdbc.update("""
                INSERT INTO mdm_quality_run(id,domain_code,field_code,field_title,required_field,model_version,cutoff,after_code,
                run_state,examined,missing_count,owner_name,request_key,started_at)
                VALUES(?,?,?,?,?,?,?,'','RUNNING',0,0,?,?,?)
                """,id,scope,field,selected.title(),selected.required(),model.version(),cutoff,a.username(),key,now());
        db.audit(a.username(),"QUALITY_START",id,scope+" · "+field+" · V"+model.version()+" · "+cutoff);
        return run(scope,id,false);
    }
    @Transactional(readOnly=true)
    public Run detail(Actor a,String requested,String id) {
        return run(scope(a,requested,false),id,false);
    }
    @Transactional(readOnly=true)
    public Page<Run> list(Actor a,String requested,int page) {
        String scope=scope(a,requested,false);
        require(page>=1 && page<=10000,"页码无效");
        return new Page<>(db.jdbc.query("SELECT * FROM mdm_quality_run WHERE domain_code=? ORDER BY started_at DESC,id DESC LIMIT 25 OFFSET ?",
                this::map,scope,(page-1)*25),db.count("SELECT COUNT(*) FROM mdm_quality_run WHERE domain_code=?",scope),page,25);
    }

    /** 每步最多扫描100个业务编码；并发重放同一检查点只前进一次。 */
    @Transactional(rollbackFor=Exception.class)
    public Run advance(Actor a,String requested,String id,Step input) {
        String scope=scope(a,requested,true);
        require(input!=null && input.after()!=null,"缺少检查点");
        Run run=run(scope,id,true);
        if(!"RUNNING".equals(run.state()) || !run.after().equals(input.after())) {
            return run;
        }
        List<Snapshot> rows=db.jdbc.query("""
                SELECT p.business_code,p.lifecycle,p.revision,p.payload_json FROM (
                    SELECT business_code,MAX(event_id) AS last_event FROM mdm_publication
                    WHERE domain_code=? AND business_code>? AND event_id<=? GROUP BY business_code
                    ORDER BY business_code LIMIT ?
                ) w JOIN mdm_publication p ON p.event_id=w.last_event ORDER BY p.business_code
                """,(r,n)->new Snapshot(r.getString(1),r.getString(2),r.getInt(3),r.getString(4)),scope,run.after(),run.cutoff(),WINDOW+1);
        String cursor=run.after();
        long examined=run.examined();
        List<Object[]> gaps=new ArrayList<>();
        for(Snapshot row:rows.subList(0,Math.min(WINDOW,rows.size()))) {
            cursor=row.code();
            if("ACTIVE".equals(row.state())) {
                examined++;
                Map<String,String> values=db.values(row.json());
                if(values.getOrDefault(run.field(),"").isBlank()) {
                    gaps.add(new Object[]{id,row.code(),values.get("NAME"),row.revision()});
                }
            }
        }
        if(!gaps.isEmpty()) {
            db.jdbc.batchUpdate("INSERT INTO mdm_quality_gap VALUES(?,?,?,?)",gaps);
        }
        boolean done=rows.size()<=WINDOW;
        db.jdbc.update("UPDATE mdm_quality_run SET after_code=?,examined=?,missing_count=?,run_state=?,finished_at=? WHERE id=?",
                cursor,examined,run.missing()+gaps.size(),done?"FINISHED":"RUNNING",done?now():null,id);
        if(done) {
            db.audit(a.username(),"QUALITY_FINISH",id,scope+" · 检查 "+examined+" 条，缺值 "+(run.missing()+gaps.size())+" 条");
        }
        return run(scope,id,false);
    }
    @Transactional(rollbackFor=Exception.class)
    public Run cancel(Actor a,String requested,String id) {
        String scope=scope(a,requested,true);
        Run run=run(scope,id,true);
        if(a.role()!=Role.ADMIN && !run.owner().equals(a.username())) {
            throw forbidden("只能终止本人发起的检查");
        }
        if("CANCELLED".equals(run.state())) {
            return run;
        }
        conflict("RUNNING".equals(run.state()),"已完成的检查不能终止");
        db.jdbc.update("UPDATE mdm_quality_run SET run_state='CANCELLED',finished_at=? WHERE id=?",now(),id);
        db.audit(a.username(),"QUALITY_CANCEL",id,scope+" · "+run.field());
        return run(scope,id,false);
    }
    @Transactional(readOnly=true)
    public Page<Gap> gaps(Actor a,String requested,String id,int page) {
        String scope=scope(a,requested,false);
        require(page>=1 && page<=10000,"页码无效");
        Run run=run(scope,id,false);
        List<Gap> rows=db.jdbc.query("""
                SELECT g.business_code,g.display_name,g.revision,m.lifecycle,m.payload_json,m.revision,
                    c.id,c.lifecycle,c.owner_name,f.attempt_no,
                    EXISTS(SELECT 1 FROM mdm_quality_fix fx JOIN mdm_quality_run rx ON rx.id=fx.run_id
                    JOIN mdm_change cx ON cx.id=fx.change_id WHERE fx.business_code=g.business_code AND rx.domain_code=m.domain_code
                    AND rx.field_code=? AND cx.lifecycle IN ('DRAFT','SUBMITTED','REJECTED'))
                FROM mdm_quality_gap g JOIN mdm_master m ON m.domain_code=? AND m.business_code=g.business_code
                LEFT JOIN mdm_quality_fix f ON f.run_id=g.run_id AND f.business_code=g.business_code AND f.attempt_no=(
                    SELECT MAX(p.attempt_no) FROM mdm_quality_fix p WHERE p.run_id=g.run_id AND p.business_code=g.business_code)
                LEFT JOIN mdm_change c ON c.id=f.change_id
                WHERE g.run_id=? ORDER BY g.business_code LIMIT 25 OFFSET ?
                """,(rs,n)->{
            String state=rs.getString(4);
            if("ACTIVE".equals(state)) {
                state=db.values(rs.getString(5)).getOrDefault(run.field(),"").isBlank()?"MISSING":"FILLED";
            }
            String status=rs.getString(8),owner=rs.getString(9);
            boolean visible=visible(a,status,owner);
            return new Gap(rs.getString(1),rs.getString(2),rs.getInt(3),state,rs.getInt(6),visible?rs.getString(7):null,
                    visible?status:status==null?null:"RESTRICTED",visible?owner:null,rs.getInt(10),
                    (a.role()==Role.ADMIN||a.role()==Role.STEWARD)&&!"CANCELLED".equals(run.state())&&"MISSING".equals(state)&&!rs.getBoolean(11));
        },run.field(),scope,id,(page-1)*25);
        return new Page<>(rows,run.missing(),page,25);
    }

    private boolean visible(Actor a,String status,String owner) {
        return status!=null && (a.role()==Role.ADMIN || a.username().equals(owner)
                || (a.role()==Role.REVIEWER && !List.of("DRAFT","CANCELLED").contains(status)));
    }

    /** 多次补录时保留撤销、退回和后续重办的凭据；列表不授予额外草稿权限。 */
    @Transactional(readOnly=true)
    public Page<Attempt> attempts(Actor a,String requested,String id,String requestedCode,int page) {
        String scope=scope(a,requested,false),business=code(requestedCode,64);
        require(page>=1 && page<=10000,"页码无效");
        run(scope,id,false);
        if(db.count("SELECT COUNT(*) FROM mdm_quality_gap WHERE run_id=? AND business_code=?",id,business)==0) {
            throw missing("未找到本次检查的缺值明细");
        }
        var rows=db.jdbc.query("""
                SELECT f.attempt_no,c.id,c.lifecycle,c.owner_name,c.base_revision,c.updated_at
                FROM mdm_quality_fix f JOIN mdm_change c ON c.id=f.change_id WHERE f.run_id=? AND f.business_code=?
                ORDER BY f.attempt_no DESC LIMIT 25 OFFSET ?
                """,(r,n)->visible(a,r.getString(3),r.getString(4))?
                new Attempt(r.getInt(1),r.getString(2),r.getString(3),r.getString(4),r.getInt(5),r.getLong(6)):
                new Attempt(r.getInt(1),null,"RESTRICTED",null,0,0),id,business,(page-1)*25);
        return new Page<>(rows,db.count("SELECT COUNT(*) FROM mdm_quality_fix WHERE run_id=? AND business_code=?",id,business),page,25);
    }

    /** 只创建普通更新草稿，不改黄金值；同一档案字段在不同检查中也不能被重复领取。 */
    @Transactional(rollbackFor=Exception.class)
    public Change repair(Actor a,String requested,String id,String requestedCode,Repair input) {
        String scope=scope(a,requested,true),business=code(requestedCode,64);
        require(input!=null,"缺少补录内容");
        String value=required(input.value(),500,"补录值"),reason=required(input.reason(),500,"修订原因"),key=code(input.requestKey(),64);
        String fingerprint=digest(db.json(List.of(scope,id,business,value,input.revision(),input.modelVersion(),reason)));
        db.lockWrites();
        Run run=run(scope,id,true);
        var previous=db.first("SELECT change_id,request_hash FROM mdm_quality_fix WHERE actor_name=? AND request_key=?",
                (r,n)->List.of(r.getString(1),r.getString(2)),a.username(),key);
        if(previous!=null) {
            conflict(previous.get(1).equals(fingerprint),"请求号已用于其他补录内容");
            return governance.visibleChange(a,previous.get(0));
        }
        Proposal proposal=prepare(scope,run,business,value,input.revision(),input.modelVersion(),reason);
        Change result=governance.draft(a,proposal);
        long attempt=db.count("SELECT COALESCE(MAX(attempt_no),0)+1 FROM mdm_quality_fix WHERE run_id=? AND business_code=?",id,business);
        db.jdbc.update("INSERT INTO mdm_quality_fix(run_id,business_code,attempt_no,change_id,actor_name,request_key,request_hash) VALUES(?,?,?,?,?,?,?)",
                id,business,attempt,result.id(),a.username(),key,fingerprint);
        db.audit(a.username(),"QUALITY_REPAIR",id,business+" · "+run.field()+" · "+result.id());
        return result;
    }

    /** 单条创建、批量预检和提交共用同一套归属、版本和缺值检查。 */
    Proposal prepare(String scope,Run run,String business,String value,int revision,int modelVersion,String reason) {
        conflict(!"CANCELLED".equals(run.state()),"已终止的检查不能发起修订");
        String id=run.id();
        if(db.count("SELECT COUNT(*) FROM mdm_quality_gap WHERE run_id=? AND business_code=?",id,business)==0) {
            throw missing("未找到本次检查的缺值明细");
        }
        Model model=models.model(scope);
        conflict(model.version()==modelVersion && model.fields().stream().anyMatch(f->f.code().equals(run.field())),
                "模型或检查字段已变化，请重新核对");
        Master target=models.find(scope,business);
        conflict(target!=null && "ACTIVE".equals(target.status()) && target.revision()==revision,"档案状态或版本已变化，请刷新");
        conflict(target.values().getOrDefault(run.field(),"").isBlank(),"字段已补齐，无需重复申请");
        conflict(db.count("""
                SELECT COUNT(*) FROM mdm_quality_fix f JOIN mdm_quality_run r ON f.run_id=r.id
                JOIN mdm_change c ON c.id=f.change_id
                WHERE r.domain_code=? AND r.field_code=? AND f.business_code=? AND c.lifecycle IN ('DRAFT','SUBMITTED','REJECTED')
                """,scope,run.field(),business)==0,"此档案字段已有未办结的补录申请");
        var values=new java.util.LinkedHashMap<>(target.values());
        values.put(run.field(),value);
        return new Proposal(scope,business,Operation.UPDATE,values,target.revision(),null,null,reason,model.version());
    }
}
