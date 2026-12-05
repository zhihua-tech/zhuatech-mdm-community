package cn.zhuatech.mdmstandard;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static cn.zhuatech.mdmstandard.AccessService.*;
import static cn.zhuatech.mdmstandard.MdmException.*;
import static cn.zhuatech.mdmstandard.MdmStore.*;
import static cn.zhuatech.mdmstandard.MdmTypes.*;

/** 上海如静知华信息科技有限公司 · 将同一检查的多条缺值一次送入独立治理，不直接发布黄金记录。 */
@Service
public class QualityBatches {
    public record Row(String code,int revision,String value) { }
    public record Input(List<Row> rows,int modelVersion,String reason,String requestKey) { }
    public record Checked(String code,String value,List<Issue> issues) { }
    public record Preview(boolean ready,List<Checked> rows) { }
    public record Header(String id,String owner,String reason,int modelVersion,long createdAt,int size,int published,int cancelled) { }
    public record Detail(Header batch,List<Map<String,Object>> items) { }
    private final MdmStore db;
    private final ModelService models;
    private final GovernanceService governance;
    private final QualityService quality;
    public QualityBatches(MdmStore db,ModelService models,GovernanceService governance,QualityService quality) {
        this.db=db;this.models=models;this.governance=governance;this.quality=quality;
    }
    private String scope(Actor a,String d) { allow(a,Role.ADMIN,Role.STEWARD);return domain(a,d); }
    private Input normalize(Input input) {
        require(input!=null && input.rows()!=null && !input.rows().isEmpty() && input.rows().size()<=25,"请选择 1 至 25 条缺值明细");
        var rows=new TreeMap<String,Row>();
        for(var row:input.rows()) {
            require(row!=null && row.revision()>0,"缺少明细或档案版本");
            String c=code(row.code(),64);
            require(rows.put(c,new Row(c,row.revision(),required(row.value(),200,c+" 的补录值")))==null,"档案编码重复："+c);
        }
        return new Input(List.copyOf(rows.values()),input.modelVersion(),required(input.reason(),500,"补录原因"),code(input.requestKey(),64));
    }
    private Preview check(Actor a,QualityService.Run run,Input input) {
        Model model=models.model(run.domain());
        conflict(model.version()==input.modelVersion(),"模型已变化，请重新核对");
        conflict(!"CANCELLED".equals(run.state()),"已终止的检查不可补录");
        var field=model.fields().stream().filter(f->f.code().equals(run.field())).findFirst().orElseThrow(()->missing("检查字段已不可用"));
        var results=new ArrayList<Checked>();
        var groups=new HashMap<String,List<String>>();
        for(var row:input.rows()) {
            try {
                var plan=quality.prepare(run.domain(),run,row.code(),row.value(),row.revision(),model.version(),input.reason());
                var checked=governance.validateDraft(a,plan);
                String value=checked.values().get(run.field());
                if(checked.valid() && Boolean.TRUE.equals(field.unique())) {
                    groups.computeIfAbsent(normalized(value),k->new ArrayList<>()).add(row.code());
                }
                results.add(new Checked(row.code(),value,new ArrayList<>(checked.issues())));
            } catch(MdmException ex) {
                results.add(new Checked(row.code(),row.value(),new ArrayList<>(List.of(new Issue(run.field(),"ERROR",ex.getMessage())))));
            }
        }
        for(var same:groups.values()) {
            if(same.size()>1) {
                results.stream().filter(v->same.contains(v.code())).forEach(v->v.issues().add(new Issue(run.field(),"ERROR","批内唯一值重复："+String.join("、",same))));
            }
        }
        return new Preview(results.stream().flatMap(r->r.issues().stream()).noneMatch(i->"ERROR".equals(i.severity())),results);
    }
    @Transactional(readOnly=true)
    public Preview preview(Actor a,String d,String id,Input raw) {
        String domain=scope(a,d);
        return check(a,quality.detail(a,domain,id),normalize(raw));
    }
    /** 拿写锁后重检；整组草稿、检查凭据和审计要么全部存在，要么都不存在。 */
    @Transactional(rollbackFor=Exception.class)
    public Detail create(Actor a,String d,String id,Input raw) {
        String domain=scope(a,d);var input=normalize(raw);
        db.lockWrites();
        var run=quality.detail(a,domain,id);
        String hash=digest(db.json(List.of(domain,id,input.rows(),input.reason(),input.modelVersion())));
        var prior=db.first("SELECT id,request_hash FROM mdm_quality_batch WHERE actor_name=? AND request_key=?",
                (r,n)->List.of(r.getString(1),r.getString(2)),a.username(),input.requestKey());
        if(prior!=null) {
            conflict(hash.equals(prior.get(1)),"批次请求号已用于其他内容");
            return detail(a,domain,id,prior.get(0));
        }
        var checked=check(a,run,input);
        if(!checked.ready()) {
            var issues=checked.rows().stream().flatMap(r->r.issues().stream().filter(i->"ERROR".equals(i.severity()))
                    .map(i->new Issue(r.code(),"ERROR",i.message()))).toList();
            throw new MdmException(HttpStatus.UNPROCESSABLE_ENTITY,"整批未创建，请核对明细",issues);
        }
        String batch=id();
        db.jdbc.update("INSERT INTO mdm_quality_batch(id,run_id,actor_name,request_key,request_hash,request_reason,model_version,created_at) VALUES(?,?,?,?,?,?,?,?)",
                batch,id,a.username(),input.requestKey(),hash,input.reason(),input.modelVersion(),now());
        for(var row:input.rows()) {
            Change draft=quality.repair(a,domain,id,row.code(),new QualityService.Repair(row.value(),row.revision(),input.modelVersion(),input.reason(),digest(batch+"/"+row.code())));
            conflict(db.jdbc.update("UPDATE mdm_quality_fix SET batch_id=? WHERE change_id=? AND batch_id IS NULL",batch,draft.id())==1,"已有批次关联，未创建整批");
        }
        db.audit(a.username(),"QUALITY_BATCH",batch,domain+" · "+run.field()+" · "+input.rows().size()+" 条 · "+id);
        return detail(a,domain,id,batch);
    }
    private static final String HEAD="""
            SELECT b.id,b.actor_name,b.request_reason,b.model_version,b.created_at,
            (SELECT COUNT(*) FROM mdm_quality_fix f WHERE f.batch_id=b.id) AS num,
            (SELECT COUNT(*) FROM mdm_quality_fix f JOIN mdm_change c ON c.id=f.change_id WHERE f.batch_id=b.id AND c.lifecycle='PUBLISHED') AS published,
            (SELECT COUNT(*) FROM mdm_quality_fix f JOIN mdm_change c ON c.id=f.change_id WHERE f.batch_id=b.id AND c.lifecycle='CANCELLED') AS cancelled
            FROM mdm_quality_batch b WHERE b.run_id=?
            """;
    private static Header header(java.sql.ResultSet r,int n) throws java.sql.SQLException {
        return new Header(r.getString(1),r.getString(2),r.getString(3),r.getInt(4),r.getLong(5),r.getInt(6),r.getInt(7),r.getInt(8));
    }
    @Transactional(readOnly=true)
    public Page<Header> list(Actor a,String d,String id,int page) {
        quality.detail(a,scope(a,d),id);
        require(page>=1&&page<=10000,"页码无效");
        boolean admin=a.role()==Role.ADMIN;
        String where=admin?"":" AND b.actor_name=?";
        List<Object> args=new ArrayList<>(List.of(id));
        if(!admin) {
            args.add(a.username());
        }
        long count=db.count("SELECT COUNT(*) FROM mdm_quality_batch b WHERE b.run_id=?"+where,args.toArray());
        args.add((page-1)*25);
        return new Page<>(db.jdbc.query(HEAD+where+" ORDER BY b.created_at DESC,b.id DESC LIMIT 25 OFFSET ?",QualityBatches::header,args.toArray()),count,page,25);
    }
    @Transactional(readOnly=true)
    public Detail detail(Actor a,String d,String id,String batch) {
        quality.detail(a,scope(a,d),id);
        Header h=db.first(HEAD+" AND b.id=?",QualityBatches::header,id,batch);
        if(h==null || a.role()!=Role.ADMIN&&!a.username().equals(h.owner())) {
            throw missing("补录批次不存在或不可见");
        }
        return new Detail(h,db.jdbc.queryForList("""
                SELECT f.business_code AS code,c.base_revision,c.id AS change_id,c.lifecycle AS status
                FROM mdm_quality_fix f JOIN mdm_change c ON c.id=f.change_id WHERE f.batch_id=? ORDER BY f.business_code
                """,batch));
    }
}
