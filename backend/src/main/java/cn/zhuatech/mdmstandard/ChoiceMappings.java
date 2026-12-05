package cn.zhuatech.mdmstandard;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static cn.zhuatech.mdmstandard.AccessService.*;
import static cn.zhuatech.mdmstandard.MdmException.*;
import static cn.zhuatech.mdmstandard.MdmStore.*;
import static cn.zhuatech.mdmstandard.MdmTypes.*;

/** 上海如静知华信息科技有限公司 · 来源字典翻译；不改变原始输入或直接发布主数据。 */
@Service
public class ChoiceMappings {
    public record Rule(String source,String field,String external,String canonical,boolean enabled,int version,String owner,long at,String reason) { }
    public record Catalog(int version,List<Rule> rules) { }
    public record Edit(String field,String external,String canonical,Boolean enabled,int version,int modelVersion,String reason) { }
    public record Evidence(String field,String raw,String standard,int ruleVersion) { }
    public record Translation(BatchRow row,List<Evidence> evidence) { }
    private final MdmStore db;
    private static final java.util.regex.Pattern EXTERNAL=java.util.regex.Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.-]{0,63}");
    private final ModelService models;
    public ChoiceMappings(MdmStore db,ModelService models) { this.db=db;this.models=models; }
    private static final String LATEST="""
            SELECT r.* FROM mdm_choice_rule r WHERE r.domain_code=? AND NOT EXISTS (
                SELECT 1 FROM mdm_choice_rule n WHERE n.domain_code=r.domain_code AND n.source_code=r.source_code
                    AND n.field_code=r.field_code AND n.external_code=r.external_code AND n.rule_version>r.rule_version)
            """;
    private static Rule map(java.sql.ResultSet rs,int n) throws java.sql.SQLException {
        return new Rule(rs.getString("source_code"),rs.getString("field_code"),rs.getString("external_code"),rs.getString("canonical_value"),
                rs.getBoolean("enabled"),rs.getInt("rule_version"),rs.getString("owner_name"),rs.getLong("changed_at"),rs.getString("reason"));
    }
    Catalog catalog(String scope,String source) {
        var rules=db.jdbc.query(LATEST+" AND r.source_code=? ORDER BY r.field_code,r.external_code",ChoiceMappings::map,scope,source);
        return new Catalog(rules.stream().mapToInt(Rule::version).max().orElse(0),rules);
    }
    private void source(String source) {
        require(db.count("SELECT COUNT(*) FROM mdm_source WHERE code=?",source)==1,"来源系统未登记");
    }
    @Transactional(readOnly=true)
    public Catalog list(Actor a,String d,String s) {
        allow(a,Role.ADMIN,Role.STEWARD,Role.REVIEWER);
        String scope=domain(a,d),src=code(s,40);
        source(src);
        return catalog(scope,src);
    }
    @Transactional(readOnly=true)
    public Page<Rule> history(Actor a,String d,String s,int page) {
        allow(a,Role.ADMIN,Role.STEWARD,Role.REVIEWER);
        String scope=domain(a,d),src=code(s,40);
        source(src);
        require(page>=1 && page<=10000,"页码无效");
        var rows=db.jdbc.query("SELECT * FROM mdm_choice_rule WHERE domain_code=? AND source_code=? ORDER BY rule_version DESC LIMIT 25 OFFSET ?",
                ChoiceMappings::map,scope,src,(page-1)*25);
        return new Page<>(rows,db.count("SELECT COUNT(*) FROM mdm_choice_rule WHERE domain_code=? AND source_code=?",scope,src),page,25);
    }
    @Transactional(rollbackFor=Exception.class)
    public Catalog edit(Actor a,String d,String s,Edit input) {
        allow(a,Role.ADMIN);
        String scope=domain(a,d),src=code(s,40);
        require(input!=null && input.enabled()!=null,"请选择映射状态");
        String field=code(input.field(),40),alias=code(input.external(),64),reason=required(input.reason(),500,"变更原因");
        db.lockWrites();
        source(src);
        Model model=models.model(scope);
        Catalog catalog=catalog(scope,src);
        conflict(catalog.version()==input.version() && model.version()==input.modelVersion(),"映射或模型已变化，请刷新");
        Rule old=catalog.rules().stream().filter(r->r.external().equals(alias) && r.field().equals(field)).findFirst().orElse(null);
        require(old!=null || input.enabled(),"不存在可停用的映射");
        require(old!=null || catalog.rules().size()<500,"本来源及数据域最多登记500组字段与外部码");
        String target=input.enabled()?required(input.canonical(),200,"标准值"):old.canonical();
        if(input.enabled()) {
            require(compatible(model,field,alias,target),"目标必须是该字典字段现行选项，外部码不能占用标准值");
        }
        conflict(old==null || old.enabled()!=input.enabled() || !target.equals(old.canonical()),"映射没有变化");
        int version=catalog.version()+1;
        db.jdbc.update("INSERT INTO mdm_choice_rule VALUES(?,?,?,?,?,?,?,?,?,?)",scope,src,version,field,alias,target,input.enabled(),a.username(),now(),reason);
        db.audit(a.username(),"CHOICE_RULE",scope,src+" · "+field+" · "+alias+" → "+target+" · V"+version+" · "+(input.enabled()?"生效":"停用"));
        return catalog(scope,src);
    }
    private static boolean compatible(Model model,String field,String alias,String canonical) {
        return model.fields().stream().anyMatch(f->f.code().equals(field) && f.type()==FieldType.CHOICE &&
                f.choices().contains(canonical) && f.choices().stream().noneMatch(v->v.equalsIgnoreCase(alias)));
    }
    /** 预检与正式升版共用同一门禁。只检查当前生效规则，不追溯改写历史。 */
    static List<String> blockers(MdmStore db,Model next) {
        return db.jdbc.query(LATEST+" AND r.enabled=TRUE ORDER BY r.source_code,r.field_code,r.external_code",ChoiceMappings::map,next.code()).stream()
                .filter(r->!compatible(next,r.field(),r.external(),r.canonical()))
                .map(r->r.source()+" · "+r.field()+" · "+r.external()+" → "+r.canonical()).toList();
    }
    /** 批次只读取一次字典；同名外部码不会跨来源、域或字段互相借用。 */
    static Map<List<String>,Rule> index(Catalog catalog) {
        Map<List<String>,Rule> result=new HashMap<>();
        for(Rule r:catalog.rules()) {
            if(r.enabled()) {
                result.put(List.of(r.field(),r.external()),r);
            }
        }
        return result;
    }
    static Translation translate(Map<List<String>,Rule> rules,BatchRow row) {
        if(rules.isEmpty()) {
            return new Translation(row,List.of());
        }
        var values=new TreeMap<>(row.values());
        var matched=new ArrayList<Evidence>();
        for(var entry:values.entrySet()) {
            String value=entry.getValue();
            if(value==null || value.length()>200 || value.chars().anyMatch(Character::isISOControl)
                    || !EXTERNAL.matcher(value.strip()).matches()) {
                continue;
            }
            var rule=rules.get(List.of(entry.getKey().toUpperCase(Locale.ROOT),value.strip().toUpperCase(Locale.ROOT)));
            if(rule!=null) {
                matched.add(new Evidence(rule.field(),value,rule.canonical(),rule.version()));
                entry.setValue(rule.canonical());
            }
        }
        return new Translation(new BatchRow(row.externalCode(),row.businessCode(),values),matched);
    }
}
