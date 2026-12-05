package cn.zhuatech.mdmstandard;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static cn.zhuatech.mdmstandard.AccessService.*;
import static cn.zhuatech.mdmstandard.MdmException.*;
import static cn.zhuatech.mdmstandard.MdmStore.*;
import static cn.zhuatech.mdmstandard.MdmTypes.*;

/** 上海如静知华信息科技有限公司 · 变更审批、黄金记录版本与发布事务。 */
@Service
public class GovernanceService {
    private static final int PAGE_SIZE = 25;
    private static final String REVISION_SELECT = """
            SELECT r.revision,r.change_id,r.lifecycle,r.payload_json,r.created_at,c.business_code,c.operation,c.model_version,c.owner_name
            FROM mdm_revision r JOIN mdm_change c ON c.id=r.change_id WHERE r.master_id=?
            """;
    private final MdmStore db;
    private final ModelService modelService;
    private final MergeRecovery recovery;

    /** 按与导入查重相同的规范名称聚合；不枚举组内两两组合，也不生成治理申请。 */
    public CursorItems<DuplicateGroup> duplicateGroups(Actor actor,String requested,String after) {
        browserRole(actor);
        String scope=domain(actor,requested);
        NameRule rule=modelService.model(scope).nameRule();
        require(after.isEmpty() || after.matches("[a-f0-9]{64}"),"候选组游标无效");
        String sql="""
                SELECT m.normalized_name,MIN(m.display_name),COUNT(*) FROM mdm_master m
                WHERE m.domain_code=? AND m.lifecycle='ACTIVE' AND m.normalized_name>? AND EXISTS (
                """+MatchReview.PEERS+") GROUP BY m.normalized_name ORDER BY m.normalized_name LIMIT 26";
        var rows=db.jdbc.query(sql.replace("normalized_name",rule.column),
                (r,n)->new DuplicateGroup(r.getString(1),r.getString(2),r.getLong(3)),scope,after);
        return slice(rows,DuplicateGroup::key);
    }

    /** 跨页可选保留方和被合并方；真正保存时仍须校验双方档案版本。 */
    public CursorItems<Master> duplicateMembers(Actor actor,String requested,String key,String after,String anchor) {
        browserRole(actor);
        String scope=domain(actor,requested);
        NameRule rule=modelService.model(scope).nameRule();
        require(key.matches("[a-f0-9]{64}"),"候选组标识无效");
        String cursor=after.isEmpty()?"":code(after,64);
        String sql="""
                SELECT m.* FROM mdm_master m WHERE m.domain_code=? AND m.lifecycle='ACTIVE'
                AND m.normalized_name=? AND m.business_code>? AND EXISTS (
                """+MatchReview.PEERS+(anchor.isEmpty()?"":" AND p.business_code=?")+") ORDER BY m.business_code LIMIT 26";
        Object[] args=anchor.isEmpty()?new Object[]{scope,key,cursor}:new Object[]{scope,key,cursor,code(anchor,64)};
        var rows=db.jdbc.query(sql.replace("normalized_name",rule.column),(r,n)->modelService.masterRow(r),args);
        return slice(rows,Master::code);
    }

    private static <T> CursorItems<T> slice(List<T> rows,java.util.function.Function<T,String> key) {
        return rows.size()<=PAGE_SIZE?new CursorItems<>(rows,null):
                new CursorItems<>(rows.subList(0,PAGE_SIZE),key.apply(rows.get(PAGE_SIZE-1)));
    }

    public GovernanceService(MdmStore db, ModelService modelService,MergeRecovery recovery) {
        this.db = db;
        this.modelService = modelService;
        this.recovery=recovery;
    }

    public Page<Master> masters(Actor actor, String requestedDomain, String state, String query, int page) {
        return masters(actor,requestedDomain,state,query,page,List.of());
    }

    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Page<Master> masters(Actor actor, String requestedDomain, String state, String query, int page,List<FieldSearch.Condition> filters) {
        browserRole(actor);
        String domain = domain(actor, requestedDomain);
        require(List.of("", "ACTIVE", "RETIRED", "MERGED").contains(state), "主记录状态无效");
        require(query.length() <= 200, "搜索词过长");
        List<Object> args = new ArrayList<>(List.of(domain));
        String condition = " WHERE domain_code=?";
        if (!state.isEmpty()) {
            condition += " AND lifecycle=?";
            args.add(state);
        }
        if (!query.isBlank()) {
            String escaped = searchTerm(query);
            condition += " AND (LOWER(business_code) LIKE LOWER(?) ESCAPE '!' OR LOWER(display_name) LIKE LOWER(?) ESCAPE '!')";
            args.add("%" + escaped + "%");
            args.add("%" + escaped + "%");
        }
        if(filters==null || !filters.isEmpty()) { condition+=FieldSearch.predicate(modelService.model(domain),filters,args); }
        return page("mdm_master", condition, args, page, (rs, n) -> modelService.masterRow(rs));
    }

    public Page<Change> changes(Actor actor, String requestedDomain, String state, String query, int page, String worklist) {
        allow(actor, Role.ADMIN, Role.STEWARD, Role.REVIEWER);
        String domain = domain(actor, requestedDomain);
        require(List.of("", "DRAFT", "SUBMITTED", "REJECTED", "PUBLISHED", "CANCELLED").contains(state), "申请状态无效");
        String condition = " WHERE domain_code=?";
        List<Object> args = new ArrayList<>(List.of(domain));
        if (!state.isEmpty()) {
            condition += " AND lifecycle=?";
            args.add(state);
        }
        if (actor.role() == Role.STEWARD) {
            condition += " AND owner_name=?";
            args.add(actor.username());
        } else if (actor.role() == Role.REVIEWER) {
            condition += " AND lifecycle NOT IN ('DRAFT','CANCELLED')";
        }
        // 在计数、排序和分页之前筛选；SUBMITTED 时 reviewer_name 是本次提交人。
        switch (worklist) {
            case "PREPARE" -> {
                allow(actor, Role.ADMIN, Role.STEWARD);
                condition += " AND lifecycle IN ('DRAFT','REJECTED') AND owner_name=?";
                args.add(actor.username());
            }
            case "REVIEW" -> {
                allow(actor, Role.ADMIN, Role.REVIEWER);
                condition += " AND lifecycle='SUBMITTED' AND owner_name<>? AND (reviewer_name IS NULL OR reviewer_name<>?)";
                args.add(actor.username());
                args.add(actor.username());
            }
            default -> require("ALL".equals(worklist), "未知工作清单");
        }
        require(query.length() <= 200, "搜索词过长");
        if (!query.isBlank()) {
            String escaped = searchTerm(query);
            condition += " AND (LOWER(business_code) LIKE LOWER(?) ESCAPE '!' OR LOWER(id) LIKE LOWER(?) ESCAPE '!')";
            args.add("%" + escaped + "%");
            args.add("%" + escaped + "%");
        }
        return page("mdm_change", condition, args, page, this::mapChange);
    }

    private static String searchTerm(String query) {
        return query.strip().replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    private <T> Page<T> page(String table, String where, List<Object> args, int page,
                             org.springframework.jdbc.core.RowMapper<T> mapper) {
        require(page >= 1 && page <= 10000, "页码超出范围");
        long total = db.count("SELECT COUNT(*) FROM " + table + where, args.toArray());
        args.add(PAGE_SIZE);
        args.add((page - 1) * PAGE_SIZE);
        List<T> result = db.jdbc.query("SELECT * FROM " + table + where + " ORDER BY updated_at DESC,id LIMIT ? OFFSET ?", mapper, args.toArray());
        return new Page<>(result, total, page, PAGE_SIZE);
    }

    public Map<String, Object> detail(Actor actor, String requestedDomain, String requestedCode, boolean sourcePreview,boolean versionPreview) {
        browserRole(actor);
        Master master = master(domain(actor, requestedDomain), code(requestedCode, 64));
        var versions = versionPreview?db.jdbc.query(REVISION_SELECT + " ORDER BY r.revision DESC LIMIT 100",
                (rs,n)->mapRevision(actor,rs),master.id()):List.of();
        var links = sourcePreview ? db.jdbc.queryForList("SELECT source_code,external_code FROM mdm_crosswalk WHERE master_id=? ORDER BY source_code,external_code LIMIT 100", master.id()) : List.of();
        var candidates = "ACTIVE".equals(master.status())
                ? modelService.sameName(master.domain(), master.code(), master.name()).stream()
                        .map(item -> Map.of("code", item.code(), "name", item.name(), "revision", item.revision())).toList()
                : List.of();
        NameRule rule=modelService.model(master.domain()).nameRule();
        var matched=rule==NameRule.EXACT || !"ACTIVE".equals(master.status())?candidates:
                modelService.candidates(rule,master.domain(),master.code(),master.name(),true).stream()
                .map(item->Map.of("code",item.code(),"name",item.name(),"revision",item.revision(),
                        "basis",normalized(master.name()).equals(normalized(item.name()))?"名称一致":"企业名称主体一致")).toList();
        return Map.of("master", master, "versions", versions, "sources", links, "sameNameCandidates", candidates,"matchCandidates",matched);
    }

    /** 以来源、外部编码稳定排序，保留原详情摘要契约，同时允许浏览超过 100 条的映射。 */
    @Transactional(readOnly = true)
    public Page<SourceKey> sourceKeys(Actor actor, String requestedDomain, String requestedCode, int page) {
        browserRole(actor);
        String allowedDomain = domain(actor, requestedDomain);
        require(page >= 1 && page <= 10000, "页码超出范围");
        Master target = master(allowedDomain, code(requestedCode, 64));
        long total = db.count("SELECT COUNT(*) FROM mdm_crosswalk WHERE master_id=? AND domain_code=?", target.id(), allowedDomain);
        var rows = db.jdbc.query("""
                SELECT source_code,external_code FROM mdm_crosswalk WHERE master_id=? AND domain_code=?
                ORDER BY source_code,external_code LIMIT ? OFFSET ?
                """, (rs, n) -> new SourceKey(rs.getString(1), rs.getString(2)),
                target.id(), allowedDomain, PAGE_SIZE, (page - 1) * PAGE_SIZE);
        return new Page<>(rows, total, page, PAGE_SIZE);
    }

    /** 按主记录与版本主键读取两次发布，不受详情摘要条数限制，不返回未发布的申请。 */
    @Transactional(readOnly = true)
    public Map<String, Object> compareVersions(Actor actor, String requestedDomain, String requestedCode,
                                               int from, int to) {
        browserRole(actor);
        String allowedDomain = domain(actor, requestedDomain);
        require(from > 0 && from < to, "基准版本须大于零且早于对比版本");
        Master record = master(allowedDomain, code(requestedCode, 64));
        var pair = db.jdbc.query(REVISION_SELECT + " AND r.revision IN (?,?) ORDER BY r.revision",
                (rs,n)->mapRevision(actor,rs), record.id(), from, to);
        if (pair.size() != 2) {
            throw missing("所选已发布版本不存在");
        }
        return Map.of("before", pair.get(0), "after", pair.get(1),
                "beforeModel",modelService.modelAt(record.domain(),(int) pair.get(0).get("modelVersion")),
                "afterModel",modelService.modelAt(record.domain(),(int) pair.get(1).get("modelVersion")));
    }

    public record RevisionHeader(int revision,String status,long createdAt,String operation,int modelVersion) { }
    public record RevisionPage(int anchor,Integer nextBefore,List<RevisionHeader> items) { }

    /** 首次读取固定上界；向前翻页期间的新发布不改变已翻过的边界。列表不读取大字段。 */
    @Transactional(readOnly=true)
    public RevisionPage revisions(Actor actor,String scope,String requestedCode,Integer at,Integer before) {
        browserRole(actor);
        Master m=master(domain(actor,scope),code(requestedCode,64));
        int anchor=at==null?m.revision():at;
        require(anchor>0 && anchor<=m.revision(),"无效的档案版本上界");
        require(before==null || (at!=null && before>0 && before<=anchor),"版本翻页需要原上界和有效游标");
        int end=before==null?anchor:before-1;
        var rows=db.jdbc.query("""
                SELECT r.revision,r.lifecycle,r.created_at,c.operation,c.model_version
                FROM mdm_revision r JOIN mdm_change c ON c.id=r.change_id
                WHERE r.master_id=? AND r.revision<=? ORDER BY r.revision DESC LIMIT 26
                """,(r,n)->new RevisionHeader(r.getInt(1),r.getString(2),r.getLong(3),r.getString(4),r.getInt(5)),m.id(),end);
        return rows.size()<=PAGE_SIZE?new RevisionPage(anchor,null,rows):
                new RevisionPage(anchor,rows.get(PAGE_SIZE-1).revision(),rows.subList(0,PAGE_SIZE));
    }

    @Transactional(readOnly=true)
    public Map<String,Object> snapshot(Actor actor,String scope,String requestedCode,int revision) {
        browserRole(actor);
        Master m=master(domain(actor,scope),code(requestedCode,64));
        require(revision>0,"档案版本必须为正整数");
        var snap=db.first(REVISION_SELECT+" AND r.revision=?",(rs,n)->mapRevision(actor,rs),m.id(),revision);
        if(snap==null) { throw missing("指定已发布版本不存在"); }
        return Map.of("snapshot",snap,"model",modelService.modelAt(m.domain(),(int)snap.get("modelVersion")));
    }

    private Map<String, Object> mapRevision(Actor actor,java.sql.ResultSet rs) throws java.sql.SQLException {
        Map<String, Object> snapshot = new java.util.HashMap<>(Map.of("revision", rs.getInt(1),
                "status", rs.getString(3), "values", db.values(rs.getString(4)),
                "createdAt", rs.getLong(5), "operation", rs.getString(7), "modelVersion",rs.getInt(8)));
        if(canSeePublishedCase(actor,rs.getString(9))) { snapshot.put("changeId",rs.getString(2)); }
        // 合并去向取自该次发布，而非当前档案。
        if ("MERGED".equals(rs.getString(3))) {
            snapshot.put("mergedInto", rs.getString(6));
        }
        return snapshot;
    }

    public Validation preview(Actor actor, Proposal input) {
        allow(actor, Role.ADMIN, Role.STEWARD, Role.REVIEWER);
        return validateDraft(actor, input);
    }

    /** 只返回当前账号可读域内的生效引用，不暴露其他域的明细或数量。 */
    @Transactional(readOnly = true)
    public Page<Usage> usages(Actor actor, String requestedDomain, String requestedCode, int page) {
        browserRole(actor);
        require(page >= 1 && page <= 10000, "页码超出范围");
        Master target = master(domain(actor, requestedDomain), code(requestedCode, 64));
        String where = """
                FROM mdm_reference r JOIN mdm_master m ON r.master_id=m.id
                JOIN mdm_model d ON d.code=m.domain_code
                WHERE r.target_id=? AND m.lifecycle='ACTIVE'
                """;
        List<Object> args = new ArrayList<>(List.of(target.id()));
        if (actor.scope() != null) {
            where += " AND m.domain_code=?";
            args.add(actor.scope());
        }
        long total = db.count("SELECT COUNT(*) " + where, args.toArray());
        args.add(PAGE_SIZE);
        args.add((page - 1) * PAGE_SIZE);
        List<Usage> items = db.jdbc.query("""
                SELECT m.domain_code,d.title,m.business_code,m.display_name,r.field_code
                """ + where + " ORDER BY m.domain_code,m.business_code,r.field_code LIMIT ? OFFSET ?",
                (rs, n) -> new Usage(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getString(5)), args.toArray());
        return new Page<>(items, total, page, PAGE_SIZE);
    }

    Validation validateDraft(Actor actor, Proposal input) {
        return check(actor, input).validation();
    }

    Change visibleChange(Actor actor, String id) {
        allow(actor, Role.ADMIN, Role.STEWARD, Role.REVIEWER);
        Change change = findChange(id);
        domain(actor, change.domain());
        if ((actor.role() == Role.STEWARD && !actor.username().equals(change.owner()))
                || (actor.role() == Role.REVIEWER && List.of("DRAFT", "CANCELLED").contains(change.status()))) {
            throw missing("变更申请不存在或不可见");
        }
        return change;
    }

    /** 补录单只允许修订检查命中的字段。重新取基准时也不能覆盖其他人的新值。 */
    private void checkRepair(String id,Checked checked) {
        String field=db.first("""
                SELECT r.field_code FROM mdm_quality_fix f JOIN mdm_quality_run r ON r.id=f.run_id WHERE f.change_id=?
                """,(rs,n)->rs.getString(1),id);
        if(field==null) {
            return;
        }
        var proposed=new java.util.TreeMap<>(checked.validation().values());
        var base=new java.util.TreeMap<>(checked.target().values());
        String replacement=proposed.remove(field),before=base.remove(field);
        conflict(before==null || before.isBlank(),"现行档案已补齐该字段，请撤销本申请");
        require(replacement!=null && !replacement.isBlank() && proposed.equals(base),"补录申请仅能修改并补齐检查字段 "+field);
    }

    /** 只读预检基于保存的申请及原始来源证据，不接受客户端重写字段或目标编码。 */
    @Transactional(readOnly = true)
    public Validation checkSaved(Actor actor, String id, int revision) {
        Change change = visibleChange(actor, id);
        conflict(change.revision() == revision, "申请已更新，请刷新");
        conflict(List.of("DRAFT","REJECTED","SUBMITTED").contains(change.status()), "申请已办结");
        Checked checked = check(actor, proposal(change));
        checkRepair(id,checked);
        if (change.operation() == Operation.LINK_SOURCE) {
            checkUnboundSource(change, checked);
        } else {
            // 已发布映射可以指向本次更新的目标，但不能属于另一条黄金记录。
            String mapped = db.first("""
                    SELECT x.master_id FROM mdm_source_item i JOIN mdm_ingestion b ON b.id=i.batch_id
                    JOIN mdm_crosswalk x ON x.domain_code=b.domain_code AND x.source_code=b.source_code
                        AND x.external_code=i.external_code WHERE i.change_id=?
                    """, (rs, n) -> rs.getString(1), change.id());
            conflict(mapped == null || (checked.target() != null && mapped.equals(checked.target().id())), "来源映射已绑定其他记录");
        }
        return checked.validation();
    }

    /** 对比固定的申请基准，而不是可能已被后续发布改变的当前值。 */
    @Transactional(readOnly = true)
    public Map<String, Object> changeDetail(Actor actor, String id) {
        Change change = visibleChange(actor, id);
        Master target = modelService.find(change.domain(), change.code());
        Master mergeSource = change.mergeCode() == null ? null : modelService.find(change.domain(), change.mergeCode());
        var source = db.jdbc.queryForList("""
                SELECT i.batch_id,i.external_code,b.source_code,b.batch_key
                FROM mdm_source_item i JOIN mdm_ingestion b ON b.id=i.batch_id WHERE i.change_id=?
                """, id);
        var history = db.jdbc.queryForList("""
                SELECT event_id,username,action_code,detail,created_at FROM mdm_audit
                WHERE object_id=? AND action_code LIKE 'CHANGE!_%' ESCAPE '!' ORDER BY event_id DESC LIMIT 100
                """, id);
        var published = db.jdbc.queryForList("""
                SELECT m.business_code AS code,r.revision,r.lifecycle AS status FROM mdm_revision r
                JOIN mdm_master m ON r.master_id=m.id WHERE r.change_id=? ORDER BY m.business_code
                """, id);
        Model definition=modelService.modelAt(change.domain(),change.modelVersion());
        Map<String, String> evidence = Map.of();
        if (change.operation() == Operation.LINK_SOURCE) {
            SourceBinding binding = sourceBinding(change);
            evidence = modelService.sourceEvidence(definition, binding.values());
        }
        var base=snapshot(change.domain(), change.code(), change.baseRevision());
        var detail=new java.util.LinkedHashMap<String,Object>();
        String translated=db.first("SELECT evidence_json FROM mdm_choice_evidence WHERE change_id=?",(rs,n)->rs.getString(1),id);
        if(translated!=null) {
            detail.put("choiceEvidence",db.read(translated,new tools.jackson.core.type.TypeReference<List<ChoiceMappings.Evidence>>(){}));
        }
        var qualityOrigin=db.first("""
                SELECT r.id,r.field_code,r.field_title,g.revision FROM mdm_quality_fix f JOIN mdm_quality_run r ON r.id=f.run_id
                JOIN mdm_quality_gap g ON g.run_id=f.run_id AND g.business_code=f.business_code WHERE f.change_id=?
                """,(rs,n)->Map.of("run",rs.getString(1),"field",rs.getString(2),"title",rs.getString(3),"revision",rs.getInt(4)),id);
        if(qualityOrigin!=null) {
            detail.put("qualityOrigin",qualityOrigin);
            if(actor.role()==Role.ADMIN||actor.role()==Role.STEWARD&&actor.username().equals(change.owner())) {
                String group=db.first("SELECT batch_id FROM mdm_quality_fix WHERE change_id=?",(r,n)->r.getString(1),id);
                if(group!=null) { detail.put("qualityBatch",group); }
            }
        }
        if (change.operation()==Operation.UNMERGE && mergeSource!=null) {
            String original=recovery.originalId(mergeSource.id(),change.mergeRevision());
            if (original!=null) {
                detail.put("originalMerge",original);
                detail.put("restoredValues",snapshot(change.domain(),mergeSource.code(),change.mergeRevision()-1));
                detail.put("movedKeys",db.count("SELECT COUNT(*) FROM mdm_merge_moved_key WHERE merge_id=?",original));
            }
        }
        String saved=db.first("SELECT decisions_json FROM mdm_source_decision WHERE change_id=?",(rs,n)->rs.getString(1),id);
        if(saved!=null) {
            detail.put("authorityDecisions",db.read(saved,new tools.jackson.core.type.TypeReference<List<SourceAuthority.Decision>>(){}));
        } else if (!source.isEmpty() && change.operation()!=Operation.LINK_SOURCE) {
            var binding=sourceBinding(change);
            detail.put("authorityDecisions",SourceAuthority.resolve(definition,binding.source(),binding.values(),base).decisions());
        }
        detail.putAll(Map.of("change", change, "base", base,
                "mergeBase", snapshot(change.domain(), change.mergeCode(), change.mergeRevision()),
                "mergeCurrent", mergeSource == null ? Map.of() : mergeSource,
                "current", target == null ? Map.of() : target, "sources", source,
                "history", history, "published", published, "sourceEvidence", evidence,"model",definition));
        return detail;
    }

    private Map<String, String> snapshot(String domain, String code, Integer revision) {
        if (code == null || revision == null || revision == 0) {
            return Map.of();
        }
        Map<String, String> values = db.first("""
                SELECT r.payload_json FROM mdm_revision r JOIN mdm_master m ON m.id=r.master_id
                WHERE m.domain_code=? AND m.business_code=? AND r.revision=?
                """, (rs, n) -> db.values(rs.getString(1)), domain, code, revision);
        return values == null ? Map.of() : values;
    }

    @Transactional(rollbackFor = Exception.class)
    public Change create(Actor actor, Proposal input) {
        allow(actor, Role.ADMIN, Role.STEWARD);
        require(input.operation() != Operation.LINK_SOURCE, "仅关联来源申请必须从通过身份核验的导入批次生成");
        require(input.operation()!=Operation.UNMERGE,"撤销合并须从原合并凭据生成");
        db.lockWrites();
        return draft(actor, input);
    }

    public record RecoveryRequest(String originalChange,String reason) { }
    @Transactional(readOnly=true)
    public MergeRecovery.Plan recoveryPlan(Actor actor,String requested,String code) {
        allow(actor,Role.ADMIN,Role.STEWARD,Role.REVIEWER);
        Model model=modelService.model(domain(actor,requested));
        return recovery.plan(model,master(model.code(),code(code,64)));
    }
    @Transactional
    public Change requestRecovery(Actor actor,String requested,String code,RecoveryRequest input) {
        allow(actor,Role.ADMIN,Role.STEWARD);
        db.lockWrites();
        var plan=recoveryPlan(actor,requested,code);
        conflict(input!=null && plan.originalChange().equals(input.originalChange()),"原合并已经变化，请刷新核对");
        String scope=domain(actor,requested);
        conflict(db.count("""
            SELECT COUNT(*) FROM mdm_change WHERE domain_code=? AND operation='UNMERGE' AND business_code=? AND merge_code=?
            AND lifecycle IN ('DRAFT','SUBMITTED','REJECTED')
            """,scope,plan.kept(),plan.restored())==0,"已有未办结撤销申请");
        return draft(actor,new Proposal(scope,plan.kept(),Operation.UNMERGE,plan.keptValues(),plan.keptRevision(),
                plan.restored(),plan.restoredRevision(),input.reason()));
    }

    /** 批量接入调用者已在事务内获取写锁；每一行进入同一治理流程。 */
    Change draft(Actor actor, Proposal input) {
        Checked checked = check(actor, input);
        enforceQuality(checked.validation());
        String changeId = id();
        db.jdbc.update("""
                INSERT INTO mdm_change(id,domain_code,business_code,operation,lifecycle,proposed_json,
                base_revision,merge_code,merge_revision,request_reason,owner_name,revision,updated_at,model_version)
                VALUES(?,?,?,?,'DRAFT',?,?,?,?,?,?,1,?,?)
                """, changeId, checked.model().code(), checked.code(), input.operation().name(), db.json(checked.validation().values()),
                input.baseRevision(), input.mergeCode() == null ? null : code(input.mergeCode(), 64),
                input.mergeRevision(), required(input.reason(), 500, "申请原因"), actor.username(), now(), checked.model().version());
        db.audit(actor.username(), "CHANGE_CREATE", changeId, input.operation().name());
        return findChange(changeId);
    }

    @Transactional(rollbackFor = Exception.class)
    public Change edit(Actor actor, String id, int revision, Proposal input) {
        allow(actor, Role.ADMIN, Role.STEWARD);
        db.lockWrites();
        Change change = own(actor, id, revision);
        conflict(List.of("DRAFT", "REJECTED").contains(change.status()), "仅草稿或退回申请可以编辑");
        conflict(change.operation() != Operation.LINK_SOURCE, "来源关联证据不可编辑；需要修改时请撤销并重新导入");
        conflict(change.operation()!=Operation.UNMERGE,"恢复快照不可编辑，请撤销后重新申请");
        if (modelService.modelAt(change.domain(),change.modelVersion()).fields().stream().anyMatch(f->f.authoritySource()!=null)) {
            conflict(db.count("SELECT COUNT(*) FROM mdm_source_item WHERE change_id=?",id)==0,
                    "含权威来源规则的导入申请不可编辑；请撤销后重新导入");
        }
        require(change.domain().equals(domain(actor, input.domain())) && change.code().equals(code(input.code(), 64))
                && change.operation() == input.operation(), "不可修改申请的域、记录编码或操作类型");
        // 导入申请允许管理员修正字段，但禁止改写用于跨系统对照的记录标识。
        Checked checked = check(actor, input);
        checkRepair(id,checked);
        enforceQuality(checked.validation());
        db.jdbc.update("""
                UPDATE mdm_change SET lifecycle='DRAFT',proposed_json=?,base_revision=?,merge_code=?,
                merge_revision=?,request_reason=?,revision=revision+1,updated_at=? WHERE id=?
                """, db.json(checked.validation().values()), input.baseRevision(), input.mergeCode() == null ? null : code(input.mergeCode(), 64),
                input.mergeRevision(), required(input.reason(), 500, "申请原因"), now(), id);
        db.audit(actor.username(), "CHANGE_EDIT", id, "更新待审内容");
        return findChange(id);
    }

    @Transactional(rollbackFor = Exception.class)
    public Change transition(Actor actor, String id, String action, Decision decision) {
        db.lockWrites();
        Change change = findChange(id);
        domain(actor, change.domain());
        conflict(decision.revision() != null && change.revision() == decision.revision(), "申请已更新，请刷新");
        String note = decision.note() == null || decision.note().isBlank() ? null : required(decision.note(), 500, "办理说明");
        String next;
        switch (action) {
            case "submit" -> {
                own(actor, id, change.revision());
                conflict(List.of("DRAFT", "REJECTED").contains(change.status()), "当前状态不能提交");
                Checked checked = check(actor, proposal(change));
                checkRepair(id,checked);
                Validation validation = checked.validation();
                enforceQuality(validation);
                if (change.operation() == Operation.LINK_SOURCE) {
                    require(note != null, "请填写同一实体核对说明");
                    checkUnboundSource(change, checked);
                }
                require(validation.candidates().isEmpty() || note != null, "存在名称匹配候选，请填写核对说明");
                next = "SUBMITTED";
            }
            case "cancel" -> {
                own(actor, id, change.revision());
                conflict(List.of("DRAFT", "SUBMITTED", "REJECTED").contains(change.status()), "当前状态不能撤销");
                next = "CANCELLED";
            }
            case "approve", "reject" -> {
                allow(actor, Role.ADMIN, Role.REVIEWER);
                conflict("SUBMITTED".equals(change.status()), "申请不在待审核状态");
                conflict(!actor.username().equals(change.owner()) && !actor.username().equals(change.reviewer()),
                        "不能审核自己起草或提交的申请");
                require(note != null, "请填写审核说明");
                if ("approve".equals(action)) {
                    Checked checked=check(actor,proposal(change));
                    checkRepair(id,checked);
                    publish(change,checked);
                    next = "PUBLISHED";
                } else {
                    next = "REJECTED";
                }
            }
            default -> throw missing("未知操作");
        }
        db.jdbc.update("UPDATE mdm_change SET lifecycle=?,reviewer_name=?,review_note=?,revision=revision+1,updated_at=? WHERE id=?",
                next, actor.username(), note, now(), id);
        db.audit(actor.username(), "CHANGE_" + next, id, note == null ? next : note);
        return findChange(id);
    }

    private Change own(Actor actor, String id, int revision) {
        allow(actor, Role.ADMIN, Role.STEWARD);
        Change change = findChange(id);
        domain(actor, change.domain());
        if (!actor.username().equals(change.owner()) && actor.role() != Role.ADMIN) {
            throw forbidden("只能办理自己创建的申请");
        }
        conflict(change.revision() == revision, "申请已更新，请刷新");
        return change;
    }

    private Proposal proposal(Change change) {
        return new Proposal(change.domain(), change.code(), change.operation(), change.values(), change.baseRevision(),
                change.mergeCode(), change.mergeRevision(), change.reason(),change.modelVersion());
    }

    private Checked check(Actor actor, Proposal input) {
        Model model = modelService.model(domain(actor, input.domain()));
        conflict(input.modelVersion()==null || input.modelVersion().equals(model.version()), "模型已更新，请刷新后重新核对字段");
        String code = code(input.code(), 64);
        require(input.operation() != null, "请选择操作类型");
        Master target = modelService.find(model.code(), code);
        if (input.operation() == Operation.CREATE) {
            conflict(target == null && input.baseRevision() == 0, "记录编码已使用或基础版本不为0");
        } else {
            conflict(target != null && "ACTIVE".equals(target.status()) && target.revision() == input.baseRevision(),
                    "生效记录不存在或版本已变化，应基于最新记录重新提交");
        }
        Master source = null;
        if (input.operation()==Operation.UNMERGE) {
            source=modelService.find(model.code(),code(input.mergeCode(),64));
            var plan=recovery.plan(model,source);
            conflict(plan.kept().equals(code) && Integer.valueOf(plan.restoredRevision()).equals(input.mergeRevision())
                    && plan.keptValues().equals(input.values()),"恢复目标或快照已变化");
            return new Checked(model,code,target,source,new Validation(plan.keptValues(),List.of(),List.of()));
        }
        if (input.operation() == Operation.MERGE) {
            String sourceCode = code(input.mergeCode(), 64);
            require(!sourceCode.equals(code), "不能合并记录自身");
            source = modelService.active(model.code(), sourceCode);
            conflict(source != null && input.mergeRevision() != null && source.revision() == input.mergeRevision(), "被合并记录已变化");
            conflict(!MatchReview.excluded(db,target,source),"已核实为不同实体；请先恢复候选并重新核对");
            noReferences(source);
        } else {
            require(input.mergeCode() == null && input.mergeRevision() == null, "非合并申请不得携带合并参数");
        }
        if (input.operation() == Operation.RETIRE) {
            noReferences(target);
            return new Checked(model, code, target, null, new Validation(target.values(), List.of(), List.of()));
        }
        if (input.operation() == Operation.LINK_SOURCE) {
            conflict(target.values().equals(input.values()), "仅关联来源不得修改黄金属性");
            return new Checked(model, code, target, null, new Validation(target.values(), List.of(), List.of()));
        }
        return new Checked(model, code, target, source, modelService.validate(model, code, input.values(), target, source));
    }

    private SourceBinding sourceBinding(Change change) {
        SourceBinding binding = db.first("""
                SELECT b.source_code,i.external_code,COALESCE(e.resolved_json,i.input_json) FROM mdm_source_item i
                JOIN mdm_ingestion b ON b.id=i.batch_id LEFT JOIN mdm_choice_evidence e ON e.change_id=i.change_id WHERE i.change_id=?
                """, (rs, n) -> new SourceBinding(rs.getString(1), rs.getString(2), db.values(rs.getString(3))), change.id());
        conflict(binding != null, "找不到来源批次证据");
        return binding;
    }

    private SourceBinding checkUnboundSource(Change change, Checked checked) {
        SourceBinding binding = sourceBinding(change);
        modelService.verifySourceIdentity(checked.model(), checked.target(), binding.values());
        conflict(db.count("""
                SELECT COUNT(*) FROM mdm_crosswalk WHERE source_code=? AND domain_code=? AND external_code=?
                """, binding.source(), change.domain(), binding.externalCode()) == 0,
                "外部编码已有映射，不能重复关联或改绑");
        return binding;
    }

    static void enforceQuality(Validation validation) {
        if (!validation.valid()) {
            throw new MdmException(HttpStatus.UNPROCESSABLE_ENTITY, "质量校验不通过", validation.issues());
        }
    }

    private void noReferences(Master master) {
        conflict(db.count("SELECT COUNT(*) FROM mdm_reference WHERE target_id=?", master.id()) == 0,
                "记录仍被其他生效记录引用，请先变更引用方");
    }

    /** 版本、关系、来源映射和发布增量同事务提交，失败时整笔回滚。 */
    private void publish(Change change, Checked checked) {
        enforceQuality(checked.validation());
        Master target = checked.target();
        SourceAuthority.carryUnchanged(db,change,target,checked.model());
        if (change.operation()==Operation.UNMERGE) {
            Master source=checked.source();
            var plan=recovery.plan(checked.model(),source);
            clearIndexes(target.id());
            clearIndexes(source.id());
            writeMaster(change,target.id(),target.code(),target.revision()+1,"ACTIVE",plan.keptValues(),null);
            writeMaster(change,source.id(),source.code(),source.revision()+1,"ACTIVE",plan.restoredValues(),null);
            indexFields(checked.model(),target.id(),plan.keptValues());
            indexFields(checked.model(),source.id(),plan.restoredValues());
            // 两方索引全部恢复后再检查层级；失败时两个版本及订阅事件一起回滚。
            enforceQuality(modelService.validate(checked.model(),target.code(),plan.keptValues(),target,null));
            enforceQuality(modelService.validate(checked.model(),source.code(),plan.restoredValues(),source,null));
            recovery.returnKeys(plan,target,source);
            return;
        }
        if (change.operation() == Operation.LINK_SOURCE) {
            // 仅提交映射及追溯版本，不重建引用索引或覆盖任何现行属性。
            SourceBinding binding = checkUnboundSource(change, checked);
            db.jdbc.update("INSERT INTO mdm_crosswalk VALUES(?,?,?,?)",
                    binding.source(), change.domain(), binding.externalCode(), target.id());
            writeMaster(change, target.id(), target.code(), target.revision() + 1, "ACTIVE", target.values(), null);
            return;
        }
        Master source = checked.source();
        if (source != null) {
            recovery.capture(change.id(),source);
            clearIndexes(source.id());
            db.jdbc.update("UPDATE mdm_crosswalk SET master_id=? WHERE master_id=?", target.id(), source.id());
            writeMaster(change, source.id(), source.code(), source.revision() + 1, "MERGED", source.values(), target.code());
        }
        String id = target == null ? id() : target.id();
        String status = change.operation() == Operation.RETIRE ? "RETIRED" : "ACTIVE";
        int revision = target == null ? 1 : target.revision() + 1;
        Map<String, String> values = checked.validation().values();
        if (target == null) {
            db.jdbc.update("""
                    INSERT INTO mdm_master(id,domain_code,business_code,display_name,normalized_name,lifecycle,revision,payload_json,updated_at,org_name_key)
                    VALUES(?,?,?,?,?,?,?,?,?,?)
                    """, id, change.domain(), change.code(), values.get("NAME"), digest(normalized(values.get("NAME"))),
                    status, revision, db.json(values), now(),NameRule.CN_COMPANY.key(values.get("NAME")));
            recordPublication(change, id, change.code(), revision, status, values, null);
        } else {
            clearIndexes(id);
            writeMaster(change, id, change.code(), revision, status, values, null);
        }
        if ("ACTIVE".equals(status)) {
            indexFields(checked.model(), id, values);
            attachSource(change, id);
        }
    }

    private void clearIndexes(String id) {
        db.jdbc.update("DELETE FROM mdm_unique_value WHERE master_id=?", id);
        db.jdbc.update("DELETE FROM mdm_reference WHERE master_id=?", id);
    }

    private void indexFields(Model model, String id, Map<String, String> values) {
        for (Field field : model.fields()) {
            String value = values.get(field.code());
            if (value == null) {
                continue;
            }
            if (field.unique()) {
                db.jdbc.update("INSERT INTO mdm_unique_value VALUES(?,?,?,?)",
                        model.code(), field.code(), digest(normalized(value)), id);
            }
            if (field.type() == FieldType.REFERENCE) {
                Master referent = modelService.active(field.referenceDomain(), value);
                db.jdbc.update("INSERT INTO mdm_reference VALUES(?,?,?)", id, field.code(), referent.id());
            }
        }
    }

    private void writeMaster(Change change, String id, String code, int revision, String state,
                             Map<String, String> values, String mergedInto) {
        db.jdbc.update("""
                UPDATE mdm_master SET lifecycle=?,revision=?,display_name=?,normalized_name=?,payload_json=?,merged_into=?,updated_at=?,org_name_key=?
                WHERE id=?
                """, state, revision, values.get("NAME"), digest(normalized(values.get("NAME"))), db.json(values), mergedInto, now(),NameRule.CN_COMPANY.key(values.get("NAME")),id);
        recordPublication(change, id, code, revision, state, values, mergedInto);
    }

    private void recordPublication(Change change, String id, String code, int revision, String state,
                                   Map<String, String> values, String mergedInto) {
        if(change.operation()!=Operation.LINK_SOURCE && change.operation()!=Operation.RETIRE && !"MERGED".equals(state)) {
            // 停用和来源合并方只改生命周期，保留其最后快照的检索；撤销合并则两方均重建。
            db.jdbc.update("DELETE FROM mdm_field_index WHERE master_id=?",id);
            var indexes=SearchIndexV1.rows(id,change.domain(),modelService.model(change.domain()).fields(),values);
            if(!indexes.isEmpty()) { db.jdbc.batchUpdate(SearchIndexV1.INSERT,indexes); }
        }
        long time = now();
        String payload = db.json(values);
        db.jdbc.update("INSERT INTO mdm_revision VALUES(?,?,?,?,?,?)", id, revision, change.id(), state, payload, time);
        db.jdbc.update("""
                INSERT INTO mdm_publication(domain_code,business_code,revision,lifecycle,payload_json,merged_into,created_at,model_version)
                VALUES(?,?,?,?,?,?,?,?)
                """, change.domain(), code, revision, state, payload, mergedInto, time,change.modelVersion());
    }

    private void attachSource(Change change, String id) {
        db.jdbc.query("""
                SELECT b.source_code,i.external_code FROM mdm_source_item i JOIN mdm_ingestion b ON b.id=i.batch_id WHERE i.change_id=?
                """, rs -> {
            String source = rs.getString(1);
            String external = rs.getString(2);
            String existing = db.first("SELECT master_id FROM mdm_crosswalk WHERE source_code=? AND domain_code=? AND external_code=?",
                    (row, n) -> row.getString(1), source, change.domain(), external);
            conflict(existing == null || existing.equals(id), "来源映射已绑定其他记录");
            if (existing == null) {
                db.jdbc.update("INSERT INTO mdm_crosswalk VALUES(?,?,?,?)", source, change.domain(), external, id);
            }
        }, change.id());
    }

    private Change findChange(String id) {
        Change change = db.first("SELECT * FROM mdm_change WHERE id=?", this::mapChange, id);
        if (change == null) {
            throw missing("变更申请不存在");
        }
        return change;
    }

    private Change mapChange(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new Change(rs.getString("id"), rs.getString("domain_code"), rs.getString("business_code"),
                Operation.valueOf(rs.getString("operation")), rs.getString("lifecycle"), db.values(rs.getString("proposed_json")),
                rs.getInt("base_revision"), rs.getString("merge_code"), rs.getObject("merge_revision", Integer.class),
                rs.getString("request_reason"), rs.getString("owner_name"), rs.getString("reviewer_name"), rs.getString("review_note"),
                rs.getInt("revision"), rs.getLong("updated_at"),rs.getInt("model_version"));
    }

    private Master master(String domain, String code) {
        Master found = modelService.find(domain, code);
        if (found == null) {
            throw missing("主数据不存在");
        }
        return found;
    }

    private record Checked(Model model, String code, Master target, Master source, Validation validation) { }
    private record SourceBinding(String source, String externalCode, Map<String, String> values) { }
}
