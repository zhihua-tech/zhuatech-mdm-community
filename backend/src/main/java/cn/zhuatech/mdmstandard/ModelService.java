package cn.zhuatech.mdmstandard;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;

import static cn.zhuatech.mdmstandard.AccessService.*;
import static cn.zhuatech.mdmstandard.MdmException.*;
import static cn.zhuatech.mdmstandard.MdmStore.*;
import static cn.zhuatech.mdmstandard.MdmTypes.*;

/** 上海如静知华信息科技有限公司 · 数据模型、规范化与质量门禁。 */
@Service
public class ModelService {
    private final MdmStore db;

    public ModelService(MdmStore db) {
        this.db = db;
    }

    /** 创建数据域，同时冻结首版字段契约。 */
    @Transactional(rollbackFor = Exception.class)
    public Model create(Actor actor, Model input) {
        allow(actor, Role.ADMIN);
        db.lockWrites();
        require(db.count("SELECT COUNT(*) FROM mdm_model") < 200, "已达到200个数据域上限");
        Model model = checkedModel(input);
        requireRootAllowed(model);
        domain(actor,model.code());
        conflict(db.count("SELECT COUNT(*) FROM mdm_model WHERE code=?", model.code()) == 0, "数据域已存在");
        String schema = db.json(model.fields());
        require(schema.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 60000, "模型定义超过存储大小");
        db.jdbc.update("INSERT INTO mdm_model(code,title,schema_json,name_rule) VALUES(?,?,?,?)", model.code(), model.title(), schema,model.nameRule().name());
        db.jdbc.update("INSERT INTO mdm_model_history VALUES(?,?,?,?,?,?,?,?)",model.code(),1,model.title(),schema,actor.username(),"创建数据域",now(),model.nameRule().name());
        db.audit(actor.username(), "MODEL_CREATE", model.code(), model.title());
        return model;
    }

    List<Model> models(Actor actor) {
        browserRole(actor);
        // 限域账号在数据库按主键过滤，不加载、反序列化其他业务域的字段定义。
        String where=actor.scope()==null?"":" WHERE code=?";
        Object[] args=actor.scope()==null?new Object[0]:new Object[]{actor.scope()};
        return db.jdbc.query("SELECT code,title,schema_json,model_version,name_rule FROM mdm_model"+where+" ORDER BY code LIMIT 200", (rs, n) ->
                new Model(rs.getString(1), rs.getString(2), db.read(rs.getString(3), new TypeReference<>() { }),rs.getInt("model_version"),NameRule.valueOf(rs.getString("name_rule"))),
                args);
    }

    Model model(String domain) {
        Model model = db.first("SELECT * FROM mdm_model WHERE code=?", (rs, n) ->
                new Model(rs.getString(1), rs.getString(2), db.read(rs.getString(3), new TypeReference<>() { }),rs.getInt("model_version"),NameRule.valueOf(rs.getString("name_rule"))), domain);
        if (model == null) {
            throw missing("数据域不存在");
        }
        return model;
    }

    Model modelAt(String scope,int version) {
        Model result=db.first("SELECT title,schema_json,name_rule FROM mdm_model_history WHERE domain_code=? AND model_version=?",
                (r,n)->new Model(scope,r.getString(1),db.read(r.getString(2),new TypeReference<>(){}),version,NameRule.valueOf(r.getString(3))),scope,version);
        if (result==null) {
            throw missing("模型版本不存在");
        }
        return result;
    }

    Model checkedModel(Model input) {
        String domain = code(input.code(), 40);
        String title = required(input.title(), 100, "域名称");
        require(input.fields() != null && input.fields().size() <= 20, "每个域最多20个扩展字段");
        List<Field> fields = new ArrayList<>();
        Set<String> used = new HashSet<>(Set.of("NAME", "CODE", "EXTERNAL_CODE"));
        for (Field field : input.fields()) {
            require(field != null, "字段定义不能为空");
            String key = code(field.code(), 40);
            String label = required(field.title(), 100, "字段名称");
            require(used.add(key) && field.type() != null, "字段编码重复、保留或缺少类型");
            List<String> choices = List.of();
            String reference = null;
            if (field.type() == FieldType.CHOICE) {
                require(field.choices() != null && !field.choices().isEmpty() && field.choices().size() <= 20, "字典值需要1至20项");
                choices = field.choices().stream().map(s -> required(s, 80, "字典项")).toList();
                require(new HashSet<>(choices).size() == choices.size(), "字典项不能重复");
            } else if (field.type() == FieldType.REFERENCE) {
                reference = code(field.referenceDomain(), 40);
                if (domain.equals(reference)) {
                    require(used.add("$SELF_REFERENCE"), "同一数据域仅支持一个层级父字段");
                } else {
                    model(reference);
                }
            }
            String minimum = decimalBound(field, field.minimum(), "下限");
            String maximum = decimalBound(field, field.maximum(), "上限");
            require(minimum == null || maximum == null || new BigDecimal(minimum).compareTo(new BigDecimal(maximum)) <= 0,
                    label + "的下限不能大于上限");
            String authority = null;
            if (field.authoritySource() != null && !field.authoritySource().isBlank()) {
                authority = code(field.authoritySource(),40);
                require(db.count("SELECT COUNT(*) FROM mdm_source WHERE code=?",authority)==1,label+"的权威来源尚未登记");
            }
            var fallback=new ArrayList<String>();
            if (field.fallbackSources()!=null && !field.fallbackSources().isEmpty()) {
                require(authority!=null && field.fallbackSources().size()<=4,label+"须指定首选来源，备选来源最多4个");
                for(String raw:field.fallbackSources()) {
                    String entry=code(raw,40);
                    require(!entry.equals(authority) && !fallback.contains(entry),label+"的来源顺序包含重复项");
                    require(db.count("SELECT COUNT(*) FROM mdm_source WHERE code=?",entry)==1,label+"的备选来源尚未登记");
                    fallback.add(entry);
                }
            }
            fields.add(new Field(key, label, field.type(), Boolean.TRUE.equals(field.required()),
                    Boolean.TRUE.equals(field.unique()), choices, reference, minimum, maximum,authority,List.copyOf(fallback)));
        }
        return new Model(domain, title, fields, 1,input.nameRule()==null?NameRule.EXACT:input.nameRule());
    }

    /** 预检与正式发布复用同一套规则，发布时在数据库锁内重验。 */
    Validation validate(Model model, String businessCode, Map<String, String> input, Master current, Master mergeFrom) {
        Map<String, String> values = new TreeMap<>();
        List<Issue> issues = new ArrayList<>();
        Map<String, Field> fields = new TreeMap<>();
        fields.put("NAME", new Field("NAME", "名称", FieldType.TEXT, true, false, List.of(), null, null, null));
        model.fields().forEach(field -> fields.put(field.code(), field));
        if (input == null) {
            input = Map.of();
        }
        require(input.size() <= 21, "属性超过数量限制");
        for (Map.Entry<String, String> entry : input.entrySet()) {
            String key = code(entry.getKey(), 40);
            if (!fields.containsKey(key)) {
                issues.add(new Issue(key, "ERROR", "字段不在数据模型中"));
                continue;
            }
            require(!values.containsKey(key), "字段编码重复");
            String value = entry.getValue() == null ? "" : entry.getValue().strip();
            require(value.length() <= 200 && value.chars().noneMatch(Character::isISOControl), "字段长度超限或包含控制字符");
            values.put(key, value);
        }

        for (Field field : fields.values()) {
            String value = values.getOrDefault(field.code(), "");
            if (value.isEmpty()) {
                values.remove(field.code());
                if (field.required()) {
                    issues.add(new Issue(field.code(), "ERROR", field.title() + "必填"));
                }
                continue;
            }
            try {
                value = canonical(field, value);
                values.put(field.code(), value);
            } catch (IllegalArgumentException | DateTimeParseException exception) {
                issues.add(new Issue(field.code(), "ERROR", field.title() + "格式错误或字典值不合法"));
                continue;
            }
            if (field.type() == FieldType.DECIMAL) {
                BigDecimal number = new BigDecimal(value);
                if (field.minimum() != null && number.compareTo(new BigDecimal(field.minimum())) < 0) {
                    issues.add(new Issue(field.code(), "ERROR", field.title() + "不能小于 " + field.minimum()));
                }
                if (field.maximum() != null && number.compareTo(new BigDecimal(field.maximum())) > 0) {
                    issues.add(new Issue(field.code(), "ERROR", field.title() + "不能大于 " + field.maximum()));
                }
            }
            if (field.type() == FieldType.REFERENCE && active(field.referenceDomain(), value) == null) {
                issues.add(new Issue(field.code(), "ERROR", field.title() + "未引用生效记录"));
            } else if (field.type() == FieldType.REFERENCE && mergeFrom != null
                    && field.referenceDomain().equals(mergeFrom.domain()) && value.equals(mergeFrom.code())) {
                issues.add(new Issue(field.code(), "ERROR", "合并结果不能引用被合并记录"));
            } else if (field.type() == FieldType.REFERENCE && model.code().equals(field.referenceDomain())
                    && !validHierarchy(model.code(), field.code(), businessCode, value,current)) {
                issues.add(new Issue(field.code(), "ERROR", "上级路径无效、存在循环或移动后有档案超过100条上级关系"));
            }
            if (field.unique()) {
                String owner = db.first("SELECT master_id FROM mdm_unique_value WHERE domain_code=? AND field_code=? AND value_hash=?",
                        (rs, n) -> rs.getString(1), model.code(), field.code(), digest(normalized(value)));
                if (owner != null && (current == null || !owner.equals(current.id())) && (mergeFrom == null || !owner.equals(mergeFrom.id()))) {
                    issues.add(new Issue(field.code(), "ERROR", field.title() + "与生效记录重复"));
                }
            }
        }
        String name = values.get("NAME");
        List<Master> candidates = name == null ? List.of() : candidates(model.nameRule(),model.code(), businessCode, name,
                current!=null && current.values().equals(values));
        if (!candidates.isEmpty()) {
            issues.add(new Issue("NAME", "WARNING", model.nameRule()==NameRule.EXACT?"存在同名记录，提交和审核时请核对候选":"名称匹配命中，请核对候选档案的名称主体和登记资料"));
        }
        return new Validation(values, issues, candidates);
    }

    /** 目录与治理预检使用相同的确定性规则；同名只作为人工核对线索。 */
    List<Master> sameName(String domain, String code, String name) {
        return candidates(NameRule.EXACT,domain,code,name,true);
    }

    List<Master> candidates(NameRule rule,String domain,String code,String name,boolean useReviewedVersions) {
        String filter=useReviewedVersions ? " AND EXISTS (SELECT 1 FROM mdm_master p WHERE p.domain_code=m.domain_code"
                +" AND p.business_code=? AND "+MatchReview.UNRESOLVED+")" : "";
        String sql="""
                SELECT m.* FROM mdm_master m WHERE m.domain_code=? AND m.normalized_name=? AND m.lifecycle='ACTIVE'
                AND m.business_code<>?
                """.replace("normalized_name",rule.column)+filter+" ORDER BY m.business_code LIMIT 20";
        Object[] args=useReviewedVersions?new Object[]{domain,rule.key(name),code,code}:new Object[]{domain,rule.key(name),code};
        return db.jdbc.query(sql,(r,n)->masterRow(r),args);
    }

    /** 空上级表示根节点；强制同域父字段必填的有限树无法建立首条生效记录。 */
    static void requireRootAllowed(Model model) {
        require(model.fields().stream().noneMatch(f->model.code().equals(f.referenceDomain()) && Boolean.TRUE.equals(f.required())),
                "同域层级的上级必须可留空，以便建立根节点");
    }

    /** 上限按现有规则为100条上级边。移动整支时不能只校验被移动节点。 */
    private boolean validHierarchy(String domain, String field, String code, String parent,Master current) {
        String proposed=parent;
        int ancestors=0;
        while(parent!=null) {
            if (++ancestors>HierarchyService.MAX_EDGES || parent.equals(code)) {
                return false;
            }
            Master ancestor = active(domain, parent);
            if(ancestor==null) {
                return false;
            }
            parent = ancestor.values().get(field);
        }
        if(current==null || proposed.equals(current.values().get(field))) {
            return true;
        }
        return !HierarchyService.exceedsBelow(db,current.id(),domain,field,HierarchyService.MAX_EDGES-ancestors);
    }

    /** 关联只证明同一实体。原始输入不进入黄金属性。 */
    Map<String, String> sourceEvidence(Model model, Map<String, String> input) {
        Set<String> fields = new HashSet<>();
        fields.add("NAME");
        model.fields().forEach(field -> fields.add(field.code()));
        Map<String, String> provided = new TreeMap<>();
        require(input.size() <= 21, "属性超过数量限制");
        for (var entry : input.entrySet()) {
            String key = code(entry.getKey(), 40);
            require(fields.contains(key) && !provided.containsKey(key), "关联字段未知或重复：" + key);
            String value = entry.getValue() == null ? "" : entry.getValue().strip();
            require(value.length() <= 200 && value.chars().noneMatch(Character::isISOControl), "字段长度超限或包含控制字符");
            provided.put(key, value);
        }
        Set<String> evidenceFields = new HashSet<>();
        evidenceFields.add("NAME");
        model.fields().stream().filter(field -> Boolean.TRUE.equals(field.unique()))
                .forEach(field -> evidenceFields.add(field.code()));
        provided.keySet().retainAll(evidenceFields);
        return provided;
    }

    /** 仅查本域生效唯一值索引；多个标识分属不同档案时呈现冲突，不推荐任何一方。 */
    List<IdentityHit> identityHits(Model model, Map<String,String> input) {
        Map<String,String> evidence;
        try {
            evidence = sourceEvidence(model, input);
        } catch (MdmException malformed) {
            return List.of();
        }
        List<String> terms = new ArrayList<>();
        List<Object> args = new ArrayList<>();
        args.add(model.code());
        int supplied = 0;
        for (Field field : model.fields()) {
            String raw = evidence.getOrDefault(field.code(), "");
            if (!Boolean.TRUE.equals(field.unique()) || raw.isEmpty()) {
                continue;
            }
            try {
                String hash = digest(normalized(canonical(field,raw)));
                terms.add("(u.field_code=? AND u.value_hash=?)");
                args.add(field.code());
                args.add(hash);
            } catch (IllegalArgumentException | DateTimeParseException invalid) {
                // 仍计入已提供的标识数，不能因忽略无效标识而变为可关联。
                supplied++;
                continue;
            }
            supplied++;
        }
        if (terms.isEmpty()) {
            return List.of();
        }
        int required = supplied;
        return db.jdbc.query("""
                SELECT m.business_code,m.revision,u.field_code FROM mdm_unique_value u
                JOIN mdm_master m ON m.id=u.master_id AND m.domain_code=u.domain_code
                WHERE m.lifecycle='ACTIVE' AND u.domain_code=? AND (
                """ + String.join(" OR ",terms) + ") ORDER BY m.business_code,u.field_code", rs -> {
            Map<String,List<String>> hits = new TreeMap<>();
            Map<String,Integer> revisions = new TreeMap<>();
            while (rs.next()) {
                String code = rs.getString(1);
                hits.computeIfAbsent(code, ignored -> new ArrayList<>()).add(rs.getString(3));
                revisions.put(code,rs.getInt(2));
            }
            return hits.entrySet().stream().map(e -> new IdentityHit(e.getKey(),revisions.get(e.getKey()),
                    List.copyOf(e.getValue()),e.getValue().size()==required)).toList();
        }, args.toArray());
    }

    void verifySourceIdentity(Model model, Master target, Map<String, String> input) {
        Map<String, String> evidence = sourceEvidence(model, input);
        boolean verified = false;
        for (Field field : model.fields()) {
            String supplied = evidence.getOrDefault(field.code(), "");
            if (!Boolean.TRUE.equals(field.unique()) || supplied.isEmpty()) {
                continue;
            }
            String expected = target.values().get(field.code());
            String checked;
            try {
                checked = canonical(field, supplied);
            } catch (IllegalArgumentException | DateTimeParseException exception) {
                throw identityIssue(field.code(), field.title() + "格式不正确");
            }
            if (expected == null || !normalized(expected).equals(normalized(checked))) {
                throw identityIssue(field.code(), field.title() + "与指定档案不一致");
            }
            verified = true;
        }
        if (!verified) {
            throw identityIssue("CODE", "至少提供一个与指定档案一致的模型唯一字段；同名不能作为关联依据");
        }
    }

    private static MdmException identityIssue(String field, String message) {
        return new MdmException(org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY,
                "来源身份核验不通过", List.of(new Issue(field, "ERROR", message)));
    }

    /** 可选闭区间与业务数值使用同一十进制精度，不经浮点数转换。 */
    private static String decimalBound(Field field, String raw, String title) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        require(field.type() == FieldType.DECIMAL, field.title() + "不是数值字段，不能设置" + title);
        try {
            return canonical(field, raw.strip());
        } catch (IllegalArgumentException exception) {
            throw new MdmException(org.springframework.http.HttpStatus.BAD_REQUEST,
                    field.title() + title + "格式无效：最多18位整数、6位小数");
        }
    }

    static String canonical(Field field, String value) {
        return switch (field.type()) {
            case TEXT -> value;
            case CHOICE -> {
                if (!field.choices().contains(value)) {
                    throw new IllegalArgumentException("choice");
                }
                yield value;
            }
            case DATE -> {
                if (!value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
                    throw new IllegalArgumentException("date");
                }
                yield LocalDate.parse(value).toString();
            }
            case DECIMAL -> {
                if (!value.matches("-?[0-9]{1,18}(\\.[0-9]{1,6})?")) {
                    throw new IllegalArgumentException("decimal");
                }
                yield new BigDecimal(value).stripTrailingZeros().toPlainString();
            }
            case REFERENCE -> {
                if (!value.matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,63}")) {
                    throw new IllegalArgumentException("reference");
                }
                yield code(value, 64);
            }
        };
    }

    Master find(String domain, String businessCode) {
        return db.first("SELECT * FROM mdm_master WHERE domain_code=? AND business_code=?", (rs, n) ->
                masterRow(rs), domain, businessCode);
    }

    Master active(String domain, String businessCode) {
        Master master = find(domain, businessCode);
        return master != null && "ACTIVE".equals(master.status()) ? master : null;
    }

    Master masterRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Master(rs.getString("id"), rs.getString("domain_code"), rs.getString("business_code"),
                rs.getString("display_name"), rs.getString("lifecycle"), rs.getInt("revision"),
                db.values(rs.getString("payload_json")), rs.getString("merged_into"), rs.getLong("updated_at"));
    }
}
