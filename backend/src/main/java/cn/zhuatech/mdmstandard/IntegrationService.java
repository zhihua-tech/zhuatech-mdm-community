package cn.zhuatech.mdmstandard;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static cn.zhuatech.mdmstandard.AccessService.*;
import static cn.zhuatech.mdmstandard.MdmException.*;
import static cn.zhuatech.mdmstandard.MdmStore.*;
import static cn.zhuatech.mdmstandard.MdmTypes.*;

/** 上海如静知华信息科技有限公司 · 来源接入、幂等批次与游标分发。 */
@Service
public class IntegrationService {
    private final MdmStore db;
    private final ModelService models;
    private final GovernanceService governance;
    private final AccessService access;
    private final ChoiceMappings choices;

    public IntegrationService(MdmStore db, ModelService models, GovernanceService governance, AccessService access,ChoiceMappings choices) {
        this.choices=choices;
        this.db = db;
        this.models = models;
        this.governance = governance;
        this.access = access;
    }

    @Transactional(rollbackFor = Exception.class)
    public Source source(Actor actor, Source input) {
        allow(actor, Role.ADMIN);
        String code = code(input.code(), 40);
        String title = required(input.title(), 100, "来源名称");
        db.lockWrites();
        conflict(db.count("SELECT COUNT(*) FROM mdm_source WHERE code=?", code) == 0, "来源编码已存在");
        require(db.count("SELECT COUNT(*) FROM mdm_source") < 200, "已达到200个来源上限");
        db.jdbc.update("INSERT INTO mdm_source VALUES(?,?)", code, title);
        db.audit(actor.username(), "SOURCE_CREATE", code, title);
        return new Source(code, title);
    }

    public List<Source> sources(Actor actor) {
        allow(actor, Role.ADMIN, Role.STEWARD, Role.REVIEWER);
        return db.jdbc.query("SELECT code,title FROM mdm_source ORDER BY code", (rs, n) -> new Source(rs.getString(1), rs.getString(2)));
    }

    /**
     * 保留原始输入，生成待治理草稿；批次报错时不会留下部分申请。
     * 加购 API 接入与后台人工导入共用此事务。
     */
    @Transactional(rollbackFor = Exception.class)
    public BatchReceipt ingest(Actor actor, BatchInput input, boolean machine) {
        if (machine) {
            access.requireAddon("INGEST_API");
            allow(actor, Role.INGEST);
        } else {
            allow(actor, Role.ADMIN, Role.STEWARD);
        }
        db.lockWrites();
        BatchPlan plan = plan(actor, input, machine);
        if (plan.previous() != null) {
            return plan.previous();
        }
        if (!plan.inputIssues().isEmpty()) {
            var entry = plan.inputIssues().entrySet().iterator().next();
            List<Issue> issues = entry.getValue();
            throw new MdmException(HttpStatus.BAD_REQUEST, "导入第 " + entry.getKey() + " 条：" + issues.getFirst().message(), issues);
        }
        String id = id();
        db.jdbc.update("INSERT INTO mdm_ingestion VALUES(?,?,?,?,?,?)", id, plan.source(), plan.model().code(), plan.key(), plan.hash(), now());
        List<String> changes = new ArrayList<>();
        Set<String> codes = new HashSet<>();
        Set<List<String>> unique = new HashSet<>();
        for (int index = 0; index < plan.rows().size(); index++) {
            BatchRow row = plan.rows().get(index);
            try {
                List<SourceAuthority.Decision> evidence=new ArrayList<>();
                var translated=ChoiceMappings.translate(plan.dictionary(),row);
                Proposal proposal = proposal(plan, translated.row(), codes, new ArrayList<>(),evidence);
                Validation validation = governance.validateDraft(actor, proposal);
                validation = batchQuality(plan.model(), validation, unique);
                GovernanceService.enforceQuality(validation);
                Change change = governance.draft(actor, proposal);
                db.jdbc.update("INSERT INTO mdm_source_item VALUES(?,?,?,?)",
                        id, row.externalCode(), db.json(row.values()), change.id());
                if(!translated.evidence().isEmpty()) {
                    db.jdbc.update("INSERT INTO mdm_choice_evidence(change_id,resolved_json,evidence_json) VALUES(?,?,?)",change.id(),
                            db.json(translated.row().values()),db.json(translated.evidence()));
                }
                if (!evidence.isEmpty()) {
                    db.jdbc.update("INSERT INTO mdm_source_decision(change_id,decisions_json) VALUES(?,?)",
                            change.id(),db.json(evidence));
                }
                changes.add(change.id());
            } catch (MdmException exception) {
                throw new MdmException(exception.status(), "导入第 " + (index + 1) + " 条：" + exception.getMessage(), exception.issues());
            }
        }
        db.audit(actor.username(), "IMPORT", id, plan.source() + "/" + plan.key() + "：" + plan.rows().size() + " 条");
        return new BatchReceipt(id, plan.source(), plan.model().code(), plan.key(), changes, false);
    }

    /** 不写入申请，逐行收集当前库校验结果；入库时再次在写事务内校验。 */
    @Transactional(readOnly = true)
    public BatchPreview preview(Actor actor, BatchInput input) {
        allow(actor, Role.ADMIN, Role.STEWARD);
        BatchPlan plan = plan(actor, input, false);
        if (plan.previous() != null) {
            return new BatchPreview(true, true, List.of(),plan.mappingVersion());
        }
        List<BatchCheck> checks = new ArrayList<>();
        Set<String> codes = new HashSet<>();
        Set<List<String>> unique = new HashSet<>();
        boolean ready = true;
        for (int index = 0; index < plan.rows().size(); index++) {
            BatchRow row = plan.rows().get(index);
            List<Issue> inputIssues = plan.inputIssues().get(index + 1);
            if (inputIssues != null) {
                ready = false;
                checks.add(new BatchCheck(index + 1, row.externalCode(), row.businessCode(), null, inputIssues, List.of(), List.of(),List.of()));
                continue;
            }
            var translated=ChoiceMappings.translate(plan.dictionary(),row);
            try {
                List<Issue> notices=new ArrayList<>();
                for(var match:translated.evidence()) {
                    notices.add(new Issue(match.field(),"INFO",match.raw()+" → "+match.standard()+"（来源字典 V"+match.ruleVersion()+"）"));
                }
                Proposal proposal = proposal(plan, translated.row(), codes, notices,new ArrayList<>());
                Validation validation = batchQuality(plan.model(), governance.validateDraft(actor, proposal), unique);
                ready &= validation.valid();
                notices.addAll(validation.issues());
                checks.add(new BatchCheck(index + 1, row.externalCode(), row.businessCode(), proposal.operation(),
                        notices, validation.candidates().stream().map(Master::code).toList(),
                        proposal.operation()==Operation.CREATE && !validation.valid()
                                ? models.identityHits(plan.model(),translated.row().values()) : List.of(),translated.evidence()));
            } catch (MdmException exception) {
                ready = false;
                checks.add(new BatchCheck(index + 1, row.externalCode(), row.businessCode(), null,
                        exception.issues().isEmpty() ? List.of(new Issue("CODE", "ERROR", exception.getMessage()))
                                : exception.issues(), List.of(), !plan.linking()
                                && mapped(plan.source(),plan.model().code(),row.externalCode())==null
                                ? models.identityHits(plan.model(),translated.row().values()) : List.of(),translated.evidence()));
            }
        }
        return new BatchPreview(ready, false, checks,plan.mappingVersion());
    }

    private BatchPlan plan(Actor actor, BatchInput input, boolean machine) {
        String domain = domain(actor, input.domain());
        String source = code(input.source(), 40);
        boolean linking = Boolean.TRUE.equals(input.linkExisting());
        if (machine && linking) {
            throw forbidden("仅关联来源必须由控制台发起人工核对");
        }
        if (machine && !source.equals(actor.sourceScope())) {
            throw forbidden("当前集成账号无该来源权限");
        }
        String key = code(input.batchKey(), 64);
        require(input.rows() != null && !input.rows().isEmpty() && input.rows().size() <= 100, "每批导入1至100行");
        Map<Integer, List<Issue>> inputIssues = new TreeMap<>();
        List<BatchRow> rows = normalizedRows(input.rows(), inputIssues);
        // 普通导入保留旧哈希，既有批次可按原内容重放。
        String hash = inputIssues.isEmpty() ? digest((linking ? "LINK_SOURCE:" : "") + db.json(rows)) : null;
        Model model = models.model(domain);
        require(db.count("SELECT COUNT(*) FROM mdm_source WHERE code=?", source) == 1, "来源系统未登记");
        String[] prior = db.first("""
                SELECT id,request_hash FROM mdm_ingestion WHERE source_code=? AND domain_code=? AND batch_key=?
                """, (rs, n) -> new String[]{rs.getString(1), rs.getString(2)}, source, domain, key);
        BatchReceipt previous = null;
        if (prior != null) {
            if (actor.role() != Role.ADMIN && db.count("""
                    SELECT COUNT(*) FROM mdm_source_item i JOIN mdm_change c ON c.id=i.change_id
                    WHERE i.batch_id=? AND c.owner_name=?
                    """, prior[0], actor.username()) == 0) {
                throw forbidden("批次号已被其他接入账号使用");
            }
            conflict(prior[1].equals(hash), "批次号已存在且内容不同");
            Map<String, String> ids = new java.util.HashMap<>();
            db.jdbc.query("SELECT external_code,change_id FROM mdm_source_item WHERE batch_id=?",
                    rs -> { ids.put(rs.getString(1), rs.getString(2)); }, prior[0]);
            previous = new BatchReceipt(prior[0], source, domain, key,
                    rows.stream().map(row -> ids.get(row.externalCode())).toList(), true);
        }
        conflict(previous!=null || input.modelVersion()==null || input.modelVersion().equals(model.version()),"模型已更新，请下载当前模板并重新预检");
        var catalog=choices.catalog(domain,source);
        conflict(previous!=null || input.mappingVersion()==null || input.mappingVersion()==catalog.version(),"来源字典映射已变化，请重新预检");
        return new BatchPlan(source,model,key,hash,rows,previous,linking,inputIssues,catalog.version(),ChoiceMappings.index(catalog));
    }

    private Proposal proposal(BatchPlan plan, BatchRow row, Set<String> codes,List<Issue> notices,List<SourceAuthority.Decision> evidence) {
        String domain = plan.model().code();
        Master master = mapped(plan.source(), domain, row.externalCode());
        String code = row.businessCode();
        if (plan.linking()) {
            conflict(master == null, "外部编码已有映射，不可重复关联或改绑");
        } else if (master != null) {
            if (!master.code().equals(code)) {
                require(mergedAlias(plan.source(),row.externalCode(),domain,code,master.code()),"来源编码已绑定 " + master.code());
                notices.add(new Issue("CODE","WARNING",code+" 已合并，申请目标为 "+master.code()));
                code=master.code();
            }
            conflict("ACTIVE".equals(master.status()), "来源映射指向非生效记录");
        } else {
            conflict(models.find(domain, code) == null,
                    "新来源不得直接覆盖已有记录；如已确认同一实体，可切换到仅关联来源");
        }
        require(codes.add(code), "同批次业务编码重复");
        conflict(db.count("""
                SELECT COUNT(*) FROM mdm_ingestion b JOIN mdm_source_item i ON i.batch_id=b.id
                JOIN mdm_change c ON c.id=i.change_id
                WHERE b.source_code=? AND b.domain_code=? AND i.external_code=?
                AND c.lifecycle IN ('DRAFT','SUBMITTED','REJECTED')
                """, plan.source(), domain, row.externalCode()) == 0,
                "该来源记录已有未完结申请，请办理或撤销原申请");
        String reason = "来源 " + plan.source() + " · 批次 " + plan.key() + " · 外部编码 " + row.externalCode()
                +(code.equals(row.businessCode())?"":" · 原记录编码 "+row.businessCode()+" → "+code);
        if (plan.linking()) {
            Master target = models.active(domain, code);
            conflict(target != null, "仅关联来源需要指定生效档案编码");
            models.verifySourceIdentity(plan.model(), target, row.values());
            return new Proposal(domain, code, Operation.LINK_SOURCE, target.values(), target.revision(), null, null, reason);
        }
        boolean ranked=plan.model().fields().stream().anyMatch(SourceAuthority::ranked);
        var previous=ranked && master!=null?SourceAuthority.previous(db,master,plan.model()):List.<SourceAuthority.Decision>of();
        var resolved=SourceAuthority.resolve(plan.model(),plan.source(),row.values(),master==null?Map.of():master.values(),
                previous,plan.key(),row.externalCode());
        if(ranked) {
            evidence.addAll(resolved.decisions());
            validateReserve(plan,code,master,resolved);
        }
        for (var decision:resolved.decisions()) {
            if ("KEEP_NON_AUTHORITY".equals(decision.action())) {
                notices.add(new Issue(decision.field(),"WARNING",decision.title()+"仅采信 "+decision.authority()+"；本行不覆盖该字段"));
            } else if(decision.priority().size()>1 && decision.supplied()) {
                notices.add(new Issue(decision.field(),"WARNING",decision.title()+"："+(decision.winner()==null?
                        ("KEEP_BASELINE".equals(decision.action())?"保留人工或历史基准值":"无可用来源值"):"采用 "+decision.winner())));
            }
        }
        return new Proposal(domain, code, master == null ? Operation.CREATE : Operation.UPDATE,
                resolved.values(), master == null ? 0 : master.revision(), null, null,
                reason);
    }

    /** 备用值不覆盖现行值，但不能因未胜出而跳过格式、引用和唯一性检查。 */
    private void validateReserve(BatchPlan plan,String code,Master master,SourceAuthority.Result result) {
        Map<String,String> trial=new TreeMap<>(result.values());
        Set<String> reserve=new HashSet<>();
        for(var d:result.decisions()) {
            if(d.priority().size()>1 && d.supplied() && !d.incoming().isEmpty() && d.priority().contains(plan.source())
                    && !plan.source().equals(d.winner())) {
                trial.put(d.field(),d.incoming());
                reserve.add(d.field());
            }
        }
        if(!reserve.isEmpty()) {
            var issues=models.validate(plan.model(),code,trial,master,null).issues().stream()
                    .filter(i->reserve.contains(i.field()) && "ERROR".equals(i.severity())).toList();
            if(!issues.isEmpty()) {
                throw new MdmException(HttpStatus.UNPROCESSABLE_ENTITY,"备用来源值未通过校验",issues);
            }
        }
    }

    private Validation batchQuality(Model model, Validation validation, Set<List<String>> seen) {
        List<Issue> issues = new ArrayList<>(validation.issues());
        for (Field field : model.fields()) {
            String value = validation.values().get(field.code());
            if (Boolean.TRUE.equals(field.unique()) && value != null
                    && !seen.add(List.of(field.code(), normalized(value)))) {
                issues.add(new Issue(field.code(), "ERROR", field.title() + "与本批前序记录重复"));
            }
        }
        return new Validation(validation.values(), issues, validation.candidates());
    }

    private record BatchPlan(String source, Model model, String key, String hash, List<BatchRow> rows,
                             BatchReceipt previous, boolean linking, Map<Integer, List<Issue>> inputIssues,int mappingVersion,
                             Map<List<String>,ChoiceMappings.Rule> dictionary) { }

    /** 始终保留原行序；无效行不计算批次摘要，也不会进入草稿事务。 */
    private List<BatchRow> normalizedRows(List<BatchRow> input, Map<Integer, List<Issue>> issuesByRow) {
        List<BatchRow> result = new ArrayList<>();
        Set<String> externalCodes = new HashSet<>();
        for (int index = 0; index < input.size(); index++) {
            List<Issue> issues = new ArrayList<>();
            BatchRow row = input.get(index);
            if (row == null) {
                row = new BatchRow(null, null, null);
            }
            String external = rowCode(row.externalCode(), "EXTERNAL_CODE", "外部编码", issues);
            String business = rowCode(row.businessCode(), "CODE", "记录编码", issues);
            if (external != null && !externalCodes.add(external)) {
                issues.add(new Issue("EXTERNAL_CODE", "ERROR", "外部编码与本批前序记录重复"));
            }
            if (row.values() == null) {
                issues.add(new Issue("VALUES", "ERROR", "记录属性不能为空"));
            }
            if (!issues.isEmpty()) {
                issuesByRow.put(index + 1, issues);
            }
            result.add(issues.isEmpty() ? new BatchRow(external, business, new TreeMap<>(row.values())) : row);
        }
        return result;
    }

    private String rowCode(String value, String field, String title, List<Issue> issues) {
        try {
            return code(value, 64);
        } catch (MdmException exception) {
            issues.add(new Issue(field, "ERROR", title + "须为1至64位，以字母或数字开头，仅可包含字母、数字、点、下划线和短横线"));
            return null;
        }
    }

    /** 控制台精确反查已发布的映射；复用导入所用的同一映射关系，不查询待审的来源明细。 */
    public List<SourceMatch> lookup(Actor actor, String requestedDomain, String source, String externalCode) {
        browserRole(actor);
        String allowedDomain = domain(actor, requestedDomain);
        Master match = mapped(code(source, 40), allowedDomain, code(externalCode, 64));
        return match == null ? List.of() : List.of(new SourceMatch(match.code(), match.name(), match.status(), match.revision()));
    }

    private Master mapped(String source, String domain, String externalCode) {
        return db.first("""
                SELECT m.* FROM mdm_crosswalk x JOIN mdm_master m ON m.id=x.master_id AND m.domain_code=x.domain_code
                WHERE x.source_code=? AND x.domain_code=? AND x.external_code=?
                """, (rs, n) -> models.masterRow(rs), source, domain, externalCode);
    }

    /** 仅已绑定的外部键可沿本域已发布的合并链写入保留方；不按同名猜测目标。 */
    private boolean mergedAlias(String source,String external,String domain,String code,String target) {
        if (db.count("""
                SELECT COUNT(*) FROM mdm_ingestion b JOIN mdm_source_item i ON i.batch_id=b.id
                JOIN mdm_change c ON c.id=i.change_id WHERE b.source_code=? AND b.domain_code=? AND i.external_code=?
                AND c.business_code=? AND c.lifecycle='PUBLISHED'
                """,source,domain,external,code)==0) {
            return false;
        }
        Set<String> visited=new HashSet<>();
        String current=code;
        for (int i=0;i<100 && visited.add(current);i++) {
            String next=db.first("SELECT merged_into FROM mdm_master WHERE domain_code=? AND business_code=? AND lifecycle='MERGED'",
                    (r,n)->r.getString(1),domain,current);
            if (target.equals(next)) {
                return true;
            }
            if (next==null) {
                return false;
            }
            current=next;
        }
        return false;
    }

    public Page<Map<String, Object>> imports(Actor actor, String requestedDomain, int page) {
        allow(actor, Role.ADMIN, Role.STEWARD);
        String domain = domain(actor, requestedDomain);
        require(page >= 1 && page <= 10000, "页码无效");
        String predicate = " FROM mdm_ingestion b WHERE b.domain_code=?"
                + (actor.role() == Role.ADMIN ? "" : """
                 AND EXISTS (SELECT 1 FROM mdm_source_item i JOIN mdm_change c ON c.id=i.change_id
                 WHERE i.batch_id=b.id AND c.owner_name=?)
                """);
        Object[] args = actor.role() == Role.ADMIN ? new Object[]{domain} : new Object[]{domain, actor.username()};
        var values = new ArrayList<>(List.of(args));
        values.add(25);
        values.add((page - 1) * 25);
        var rows = db.jdbc.queryForList("SELECT b.*,(SELECT COUNT(*) FROM mdm_source_item i WHERE i.batch_id=b.id) AS row_count "
                + predicate + " ORDER BY b.created_at DESC,b.id LIMIT ? OFFSET ?", values.toArray());
        return new Page<>(rows, db.count("SELECT COUNT(*)" + predicate, args), page, 25);
    }

    public List<Map<String, Object>> importRows(Actor actor, String batchId) {
        allow(actor, Role.ADMIN, Role.STEWARD);
        String scope = db.first("SELECT domain_code FROM mdm_ingestion WHERE id=?", (rs, n) -> rs.getString(1), batchId);
        if (scope == null) {
            throw missing("批次不存在");
        }
        domain(actor, scope);
        String sql = """
                SELECT i.external_code,i.input_json,c.id AS change_id,c.business_code,c.lifecycle
                FROM mdm_source_item i JOIN mdm_change c ON c.id=i.change_id WHERE i.batch_id=?
                """;
        List<Map<String, Object>> rows = actor.role() == Role.ADMIN
                ? db.jdbc.queryForList(sql + " ORDER BY i.external_code", batchId)
                : db.jdbc.queryForList(sql + " AND c.owner_name=? ORDER BY i.external_code", batchId, actor.username());
        if (rows.isEmpty()) {
            throw missing("批次不存在或不可见");
        }
        return rows;
    }

    public Map<String, Object> feed(Actor actor, String requestedDomain, long cursor, int limit) {
        access.requireAddon("CHANGE_FEED");
        allow(actor, Role.ADMIN, Role.CONSUMER);
        String domain = domain(actor, requestedDomain);
        models.model(domain);
        require(cursor >= 0 && limit >= 1 && limit <= 200, "游标或取数范围无效");
        List<Publication> items = publications(domain, cursor, limit);
        return Map.of("items", items, "nextCursor", items.isEmpty() ? cursor : items.getLast().eventId());
    }

    /** 无状态游标与带回执的订阅共用事件解释，合并和撤销合并不另建一套消息。 */
    private static final String PUBLISHED="""
                SELECT p.*,r.change_id,c.operation,original.change_id AS reverses_change_id FROM mdm_publication p
                LEFT JOIN mdm_master m ON m.domain_code=p.domain_code AND m.business_code=p.business_code
                LEFT JOIN mdm_revision r ON r.master_id=m.id AND r.revision=p.revision
                LEFT JOIN mdm_change c ON c.id=r.change_id
                LEFT JOIN mdm_master s ON c.operation='UNMERGE' AND s.domain_code=c.domain_code AND s.business_code=c.merge_code
                LEFT JOIN mdm_revision original ON original.master_id=s.id AND original.revision=c.merge_revision
                """;
    private Publication publication(java.sql.ResultSet rs,int n) throws java.sql.SQLException {
        return new Publication(rs.getLong("event_id"), rs.getString("domain_code"), rs.getString("business_code"),
                rs.getInt("revision"), rs.getString("lifecycle"), db.values(rs.getString("payload_json")),
                rs.getString("merged_into"), rs.getLong("created_at"),rs.getInt("model_version"),
                rs.getString("change_id"),rs.getString("operation"),rs.getString("reverses_change_id"));
    }
    List<Publication> publications(String domain,long cursor,int limit) {
        return db.jdbc.query(PUBLISHED+" WHERE p.domain_code=? AND p.event_id>? ORDER BY p.event_id LIMIT ?",
                this::publication,domain,cursor,limit);
    }
    /** 每个业务编码只取截点内最后一版；不可用当前档案表的值冒充历史快照。 */
    List<Publication> snapshot(String domain,String after,long cutoff,int limit) {
        return db.jdbc.query(PUBLISHED+"""
                JOIN (SELECT business_code,MAX(event_id) AS latest FROM mdm_publication
                      WHERE domain_code=? AND business_code>? AND event_id<=? GROUP BY business_code
                      ORDER BY business_code LIMIT ?) w ON w.latest=p.event_id ORDER BY p.business_code
                """,this::publication,domain,after,cutoff,limit);
    }

    public List<Map<String, Object>> audits(Actor actor, long before) {
        allow(actor, Role.ADMIN);
        return db.jdbc.queryForList("SELECT * FROM mdm_audit WHERE event_id<? ORDER BY event_id DESC LIMIT 50", before);
    }
}
