package cn.zhuatech.mdmstandard;

import java.math.BigDecimal;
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

/** 上海如静知华信息科技有限公司 · 模型草稿、兼容性预检与不可变发布历史。 */
@Service
public class ModelContracts {
    private final MdmStore db;
    private final ModelService models;
    private final AccessService access;
    private final DraftJournal journal;
    public ModelContracts(MdmStore db, ModelService models, AccessService access,DraftJournal journal) {
        this.journal=journal;
        this.db=db;
        this.models=models;
        this.access=access;
    }
    private String adminDomain(Actor a,String d) {
        allow(a,Role.ADMIN);
        return domain(a,d);
    }
    public Model version(Actor a,String d,int v) {
        if (a.role()==Role.CONSUMER) {
            access.requireAddon("CHANGE_FEED");
        } else {
            browserRole(a);
        }
        return models.modelAt(domain(a,d),v);
    }
    public List<Map<String,Object>> history(Actor a,String d,int before) {
        browserRole(a);
        require(before>0,"版本游标无效");
        return db.jdbc.queryForList("""
                SELECT model_version,publisher,reason,published_at FROM mdm_model_history
                WHERE domain_code=? AND model_version<? ORDER BY model_version DESC LIMIT 25
                """,domain(a,d),before);
    }
    private ModelDiff.Stamp stamp(String domain,int version) {
        return db.first("SELECT publisher,published_at,reason FROM mdm_model_history WHERE domain_code=? AND model_version=?",
                (r,n)->new ModelDiff.Stamp(version,r.getString(1),r.getObject(2,Long.class),r.getString(3)),domain,version);
    }
    /** 发布版本只读，按版号取不可变快照；不受版本列表分页与当前版本影响。 */
    @Transactional(readOnly=true)
    public ModelDiff.Comparison compare(Actor actor,String d,int from,int to) {
        browserRole(actor);
        String scope=domain(actor,d);
        require(from>0 && from<to,"模型基准版本必须大于零且早于对比版本");
        var old=models.modelAt(scope,from);
        var newer=models.modelAt(scope,to);
        return new ModelDiff.Comparison(scope,stamp(scope,from),stamp(scope,to),ModelDiff.compare(old,newer));
    }
    /** 草稿以 token 核验，只允许管理员查看；不把未发布草稿冒充成下一版。 */
    @Transactional(readOnly=true)
    public ModelDiff.Comparison compareDraft(Actor actor,String d,String token) {
        var draft=expected(actor,d,token);
        Model next=draft.model(),base=models.modelAt(next.code(),next.version());
        return new ModelDiff.Comparison(base.code(),stamp(base.code(),base.version()),new ModelDiff.Stamp(null,null,null,draft.reason()),
                ModelDiff.compare(base,next));
    }
    public ModelDraft draft(Actor a,String d) {
        String scope=adminDomain(a,d);
        return db.first("SELECT * FROM mdm_model_draft WHERE domain_code=?", (r,n)->new ModelDraft(
                new Model(scope,r.getString("title"),db.read(r.getString("schema_json"),new TypeReference<>(){}),r.getInt("base_version"),NameRule.valueOf(r.getString("name_rule"))),
                r.getString("reason"),r.getString("token")),scope);
    }
    @Transactional
    public ModelDraft save(Actor a,String d,ModelDraft input) {
        String scope=adminDomain(a,d);
        require(input!=null && input.model()!=null,"缺少字段定义");
        db.lockWrites();
        Model active=models.model(scope);
        ModelDraft old=draft(a,scope);
        conflict(Objects.equals(input.token(),old==null?null:old.token()),"草稿已变化，请刷新");
        conflict(active.version().equals(input.model().version()),"生效版本已变化，请刷新");
        Model proposed=input.model();
        NameRule previousRule=old==null?active.nameRule():old.model().nameRule();
        Model next=models.checkedModel(proposed.nameRule()==null?new Model(proposed.code(),proposed.title(),proposed.fields(),proposed.version(),previousRule):proposed);
        ModelService.requireRootAllowed(next);
        require(scope.equals(next.code()),"数据域编码不能变更");
        Model clean=models.checkedModel(active);
        require(!next.equals(clean),"没有模型变更");
        for (Field f:clean.fields()) {
            Field replacement=next.fields().stream().filter(x->x.code().equals(f.code())).findFirst().orElse(null);
            require(replacement!=null && f.type()==replacement.type() && Objects.equals(f.unique(),replacement.unique())
                    && Objects.equals(f.referenceDomain(),replacement.referenceDomain()),f.code()+"：不可删除字段、更换类型、唯一键或引用目标");
        }
        String reason=required(input.reason(),500,"修订原因");
        if(old!=null && old.reason().equals(reason) && old.model().title().equals(next.title()) &&
                old.model().fields().equals(next.fields()) && old.model().nameRule()==next.nameRule()) {
            return old;
        }
        String schema=db.json(next.fields());
        require(schema.getBytes(java.nio.charset.StandardCharsets.UTF_8).length<=60000,"模型定义超过存储大小");
        String token=id();
        db.jdbc.update("DELETE FROM mdm_model_draft WHERE domain_code=?",scope);
        db.jdbc.update("INSERT INTO mdm_model_draft VALUES(?,?,?,?,?,?,?)",scope,active.version(),token,next.title(),schema,reason,next.nameRule().name());
        journal.saved(a.username(),scope,old==null?null:old.token(),token,active.version(),next.title(),schema,next.nameRule().name(),reason);
        db.audit(a.username(),"MODEL_DRAFT",scope,reason);
        return draft(a,scope);
    }
    private ModelDraft expected(Actor a,String d,String token) {
        ModelDraft draft=draft(a,d);
        conflict(draft!=null && draft.token().equals(token),"草稿已变化，请重新读取");
        return draft;
    }
    public record Impact(long activeRecords,long incompatible,long openChanges,List<String> records,List<String> changes,List<String> mappingBlockers) {
        public boolean ready(){return incompatible==0 && openChanges==0 && mappingBlockers.isEmpty();}
    }
    /** 只扫描已生效记录；旧版历史不回写。分页扫描并限制错误样本数。 */
    @Transactional(readOnly=true)
    public Impact preview(Actor a,String d,String token) {
        return assess(expected(a,d,token).model());
    }
    private Impact assess(Model next) {
        String scope=next.code();
        var blockers=ChoiceMappings.blockers(db,next);
        String pending=" FROM mdm_change WHERE domain_code=? AND lifecycle IN ('DRAFT','SUBMITTED','REJECTED')";
        long open=db.count("SELECT COUNT(*)"+pending,scope);
        List<String> changes=db.jdbc.queryForList("SELECT id"+pending+" ORDER BY id LIMIT 20",String.class,scope);
        List<Field> risky=tightened(models.model(scope),next);
        if (risky.isEmpty()) {
            long count=db.count("SELECT COUNT(*) FROM mdm_master WHERE domain_code=? AND lifecycle='ACTIVE'",scope);
            return new Impact(count,0,open,List.of(),changes,blockers);
        }
        long total=0,bad=0;
        List<String> samples=new ArrayList<>();
        String cursor="";
        while (true) {
            var rows=scan(scope,cursor,250);
            for (var row:rows) {
                var invalid=issues(risky,db.values(row.json()));
                if (!invalid.isEmpty()) {
                    bad++;
                    if (samples.size()<20) {
                        samples.add(row.code()+"："+String.join("、",invalid.stream().map(Issue::field).toList()));
                    }
                }
                total++;
                cursor=row.code();
            }
            if (rows.size()<250) {
                break;
            }
        }
        return new Impact(total,bad,open,samples,changes,blockers);
    }

    private List<Field> tightened(Model active,Model next) {
        return next.fields().stream().filter(f->{
            Field old=active.fields().stream().filter(x->x.code().equals(f.code())).findFirst().orElse(null);
            if (old==null || !Boolean.TRUE.equals(old.required()) && Boolean.TRUE.equals(f.required())) {
                return Boolean.TRUE.equals(f.required());
            }
            return f.type()==FieldType.CHOICE && !f.choices().containsAll(old.choices())
                    || f.type()==FieldType.DECIMAL && (f.minimum()!=null && (old.minimum()==null
                    || new BigDecimal(f.minimum()).compareTo(new BigDecimal(old.minimum()))>0)
                    || f.maximum()!=null && (old.maximum()==null
                    || new BigDecimal(f.maximum()).compareTo(new BigDecimal(old.maximum()))<0));
        }).toList();
    }
    private record ScanRow(String code,String name,int revision,String json) { }
    public record Affected(String code,String name,int revision,List<Issue> issues) { }

    private List<ScanRow> scan(String scope,String after,int limit) {
        return db.jdbc.query("""
                SELECT business_code,display_name,revision,payload_json FROM mdm_master
                WHERE domain_code=? AND lifecycle='ACTIVE' AND business_code>? ORDER BY business_code LIMIT ?
                """,(rs,n)->new ScanRow(rs.getString(1),rs.getString(2),rs.getInt(3),rs.getString(4)),scope,after,limit);
    }

    /** 逐窗口查找，而非截取前二十条样本。稀疏结果可以为空，同时保留续查游标。 */
    @Transactional(readOnly=true)
    public CursorItems<Affected> affected(Actor actor,String domain,String token,String after) {
        Model next=expected(actor,domain,token).model();
        String cursor=after.isEmpty()?"":code(after,64);
        List<Field> risky=tightened(models.model(next.code()),next);
        if(risky.isEmpty()) {
            return new CursorItems<>(List.of(),null);
        }
        var rows=scan(next.code(),cursor,251);
        List<Affected> items=new ArrayList<>();
        for(int i=0;i<Math.min(rows.size(),250);i++) {
            ScanRow row=rows.get(i);
            List<Issue> invalid=issues(risky,db.values(row.json()));
            if(!invalid.isEmpty()) {
                items.add(new Affected(row.code(),row.name(),row.revision(),invalid));
            }
            if(items.size()==25 || i==249) {
                return new CursorItems<>(items,i+1<rows.size()?row.code():null);
            }
        }
        return new CursorItems<>(items,null);
    }

    private List<Issue> issues(List<Field> fields,Map<String,String> values) {
        List<Issue> result=new ArrayList<>();
        for(Field f:fields) {
            String reason=incompatibility(f,values.get(f.code()));
            if(reason!=null) {
                result.add(new Issue(f.code(),"ERROR",f.title()+"："+reason));
            }
        }
        return result;
    }

    /** 与发布门禁使用相同的未办结状态；草稿替换后旧链接不得读取新版清单。 */
    @Transactional(readOnly=true)
    public Page<Map<String,Object>> blockingChanges(Actor actor,String domain,String token,int page) {
        String scope=expected(actor,domain,token).model().code();
        require(page>=1 && page<=10000,"页码无效");
        String where=" FROM mdm_change WHERE domain_code=? AND lifecycle IN ('DRAFT','SUBMITTED','REJECTED')";
        var rows=db.jdbc.queryForList("SELECT id,business_code,operation,lifecycle,owner_name"+where
                +" ORDER BY business_code,id LIMIT 25 OFFSET ?",scope,(page-1)*25);
        return new Page<>(rows,db.count("SELECT COUNT(*)"+where,scope),page,25);
    }

    private String incompatibility(Field f,String value) {
        if (value==null || value.isEmpty()) {
            return Boolean.TRUE.equals(f.required())?"草稿要求必填，当前未填写":null;
        }
        if(f.type()==FieldType.CHOICE && !f.choices().contains(value)) {
            return "现值「"+value+"」不在拟发布字典内";
        }
        if(f.type()==FieldType.DECIMAL) {
            try {
                BigDecimal number=new BigDecimal(value);
                if(f.minimum()!=null && number.compareTo(new BigDecimal(f.minimum()))<0) {
                    return "现值 "+value+" 低于下限 "+f.minimum();
                }
                if(f.maximum()!=null && number.compareTo(new BigDecimal(f.maximum()))>0) {
                    return "现值 "+value+" 高于上限 "+f.maximum();
                }
            } catch(NumberFormatException invalid) {
                return "现值不是有效数值";
            }
        }
        return null;
    }
    @Transactional
    public Model publish(Actor a,String d,String token) {
        String scope=adminDomain(a,d);
        db.lockWrites();
        ModelDraft draft=expected(a,scope,token);
        Model next=draft.model();
        ModelService.requireRootAllowed(next);
        conflict(next.version().equals(models.model(scope).version()),"生效版本已变化");
        Impact impact=assess(next);
        conflict(impact.ready(),"不能发布：不兼容档案 "+impact.incompatible()+" 条，未办结申请 "+impact.openChanges()+" 条，来源字典冲突 "+impact.mappingBlockers().size()+" 条");
        int version=next.version()+1;
        String json=db.json(next.fields());
        if (next.nameRule()==NameRule.CN_COMPANY) {
            populateCompanyKeys(scope);
        }
        db.jdbc.update("UPDATE mdm_model SET title=?,schema_json=?,model_version=?,name_rule=? WHERE code=?",next.title(),json,version,next.nameRule().name(),scope);
        db.jdbc.update("INSERT INTO mdm_model_history VALUES(?,?,?,?,?,?,?,?)",scope,version,next.title(),json,a.username(),draft.reason(),now(),next.nameRule().name());
        journal.finish(a.username(),scope,token,version);
        db.jdbc.update("DELETE FROM mdm_model_draft WHERE domain_code=?",scope);
        db.audit(a.username(),"MODEL_PUBLISH",scope,"V"+version+" "+draft.reason().substring(0,Math.min(480,draft.reason().length())));
        return models.model(scope);
    }
    @Transactional
    public void discard(Actor a,String d,String token) {
        String scope=adminDomain(a,d);
        db.lockWrites();
        expected(a,scope,token);
        journal.finish(a.username(),scope,token,null);
        db.jdbc.update("DELETE FROM mdm_model_draft WHERE domain_code=?",scope);
        db.audit(a.username(),"MODEL_DISCARD",scope,"撤销未发布模型草稿");
    }

    /** 与规则发布同事务补齐升级前的生效档案；中途失败不会启用不完整索引。 */
    private void populateCompanyKeys(String scope) {
        while (true) {
            var rows=db.jdbc.query("""
                    SELECT id,display_name FROM mdm_master WHERE domain_code=? AND lifecycle='ACTIVE' AND org_name_key IS NULL
                    ORDER BY business_code LIMIT 250
                    """,(r,n)->new Object[]{NameRule.CN_COMPANY.key(r.getString(2)),r.getString(1)},scope);
            if (rows.isEmpty()) {
                return;
            }
            db.jdbc.batchUpdate("UPDATE mdm_master SET org_name_key=? WHERE id=?",rows);
        }
    }
}
