package cn.zhuatech.mdmstandard;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

import static cn.zhuatech.mdmstandard.MdmTypes.*;

/** 上海如静知华信息科技有限公司 · 控制台与集成接口。 */
@RestController
@RequestMapping("/api")
public class MdmController {
    private final AccessService access;
    private final ModelService models;
    private final GovernanceService governance;
    private final IntegrationService integration;
    private final ModelContracts contracts;

    private final MatchReview matches;
    private final DeliveryService delivery;
    private final InitialDelivery initial;
    private final QualityService quality;
    private final QualityBatches qualityBatches;
    private final RelationPaths relations;
    private final HierarchyService hierarchy;
    private final ChoiceMappings choices;
    private final DraftJournal journal;
    private final FieldHistory fields;
    public MdmController(AccessService access, ModelService models, GovernanceService governance, IntegrationService integration, ModelContracts contracts,MatchReview matches,DeliveryService delivery,QualityService quality,HierarchyService hierarchy,ChoiceMappings choices,DraftJournal journal,FieldHistory fields,InitialDelivery initial,QualityBatches qualityBatches,RelationPaths relations) {
        this.relations=relations;
        this.qualityBatches=qualityBatches;
        this.initial=initial;
        this.fields=fields;
        this.journal=journal;
        this.choices=choices;
        this.hierarchy=hierarchy;
        this.quality=quality;
        this.delivery=delivery;
        this.matches=matches;
        this.contracts=contracts;
        this.access = access;
        this.models = models;
        this.governance = governance;
        this.integration = integration;
    }

    private Actor actor(HttpServletRequest request) {
        return (Actor) request.getAttribute(Actor.class.getName());
    }

    @GetMapping("/health")
    public Map<String, String> health() {
        return Map.of("status", "UP");
    }

    @PostMapping("/login")
    public Map<String, Object> login(@RequestBody Login input) {
        return access.login(input);
    }

    @PostMapping("/logout")
    public void logout(HttpServletRequest request) {
        access.logout(request.getHeader("Authorization"));
    }

    @GetMapping("/session")
    public Map<String, Object> session(HttpServletRequest request) {
        return Map.of("actor", actor(request), "addons", access.addons());
    }

    @GetMapping("/accounts")
    public List<Map<String, Object>> accounts(HttpServletRequest request) {
        return access.accounts(actor(request));
    }

    @PostMapping("/accounts")
    public void createAccount(HttpServletRequest request, @RequestBody AccountInput input) {
        access.create(actor(request), input);
    }

    @PutMapping("/accounts/{username}/status")
    public void accountStatus(HttpServletRequest request, @PathVariable String username, @RequestBody Enabled input) {
        access.toggle(actor(request), username, input.enabled());
    }

    @PutMapping("/password")
    public void password(HttpServletRequest request, @RequestBody PasswordChange input) {
        access.password(actor(request), input);
    }

    @GetMapping("/models")
    public List<Model> models(HttpServletRequest request) {
        return models.models(actor(request));
    }

    @PostMapping("/models")
    public Model createModel(HttpServletRequest request, @RequestBody Model input) {
        return models.create(actor(request), input);
    }

    @GetMapping("/models/{domain}/versions")
    public List<Map<String,Object>> versions(HttpServletRequest req,@PathVariable String domain,@RequestParam(defaultValue="2147483647") int before) {
        return contracts.history(actor(req),domain,before);
    }
    @GetMapping("/models/{domain}/versions/{version}")
    public Model modelVersion(HttpServletRequest req,@PathVariable String domain,@PathVariable int version) {
        return contracts.version(actor(req),domain,version);
    }
    @GetMapping("/models/{domain}/versions/compare")
    public ModelDiff.Comparison compareModels(HttpServletRequest req,@PathVariable String domain,@RequestParam int from,@RequestParam int to) {
        return contracts.compare(actor(req),domain,from,to);
    }
    @GetMapping("/models/{domain}/draft/compare")
    public ModelDiff.Comparison compareModelDraft(HttpServletRequest req,@PathVariable String domain,@RequestParam String token) {
        return contracts.compareDraft(actor(req),domain,token);
    }
    @GetMapping("/models/{domain}/draft")
    public ModelDraft modelDraft(HttpServletRequest req,@PathVariable String domain) {
        return contracts.draft(actor(req),domain);
    }
    @GetMapping("/models/{domain}/draft-history")
    public Page<DraftJournal.Entry> journalList(HttpServletRequest req,@PathVariable String domain,@RequestParam(defaultValue="1") int page,
                                                @RequestParam(required=false) Integer publishedVersion) {
        return journal.list(actor(req),domain,page,publishedVersion);
    }
    @GetMapping("/models/{domain}/draft-history/{number}")
    public DraftJournal.Review journalEntry(HttpServletRequest req,@PathVariable String domain,@PathVariable long number) {
        return journal.detail(actor(req),domain,number);
    }
    @PutMapping("/models/{domain}/draft")
    public ModelDraft saveDraft(HttpServletRequest req,@PathVariable String domain,@RequestBody ModelDraft input) {
        return contracts.save(actor(req),domain,input);
    }
    @GetMapping("/models/{domain}/impact")
    public ModelContracts.Impact impact(HttpServletRequest req,@PathVariable String domain,@RequestParam String token) {
        return contracts.preview(actor(req),domain,token);
    }
    @GetMapping("/models/{domain}/impact/records")
    public CursorItems<ModelContracts.Affected> affected(HttpServletRequest req,@PathVariable String domain,@RequestParam String token,
            @RequestParam(defaultValue="") String after) {
        return contracts.affected(actor(req),domain,token,after);
    }
    @GetMapping("/models/{domain}/impact/changes")
    public Page<Map<String,Object>> blockingChanges(HttpServletRequest req,@PathVariable String domain,@RequestParam String token,
            @RequestParam(defaultValue="1") int page) {
        return contracts.blockingChanges(actor(req),domain,token,page);
    }
    @PostMapping("/models/{domain}/publish")
    public Model publishModel(HttpServletRequest req,@PathVariable String domain,@RequestParam String token) {
        return contracts.publish(actor(req),domain,token);
    }
    @PostMapping("/models/{domain}/discard")
    public void discardModel(HttpServletRequest req,@PathVariable String domain,@RequestParam String token) {
        contracts.discard(actor(req),domain,token);
    }

    @GetMapping("/hierarchies/{domain}")
    public HierarchyService.Branch hierarchy(HttpServletRequest request,@PathVariable String domain,
             @RequestParam(defaultValue="") String parent,@RequestParam(defaultValue="") String after) {
        return hierarchy.branch(actor(request),domain,parent,after);
    }
    @GetMapping("/masters")
    public Page<Master> masters(HttpServletRequest request, @RequestParam String domain,
                               @RequestParam(defaultValue = "") String status, @RequestParam(defaultValue = "") String q,
                               @RequestParam(defaultValue = "1") int page) {
        return governance.masters(actor(request), domain, status, q, page);
    }

    @PostMapping("/masters/search")
    public Page<Master> search(HttpServletRequest req,@RequestBody FieldSearch.Request input) {
        return governance.masters(actor(req),input.domain(),input.status()==null?"":input.status(),
                input.q()==null?"":input.q(),input.page()==null?1:input.page(),input.filters());
    }

    @GetMapping("/masters/{domain}/{code}")
    public Map<String, Object> master(HttpServletRequest request, @PathVariable String domain, @PathVariable String code,
            @RequestParam(defaultValue = "true") boolean sourcePreview,@RequestParam(defaultValue="true") boolean versionPreview) {
        return governance.detail(actor(request), domain, code, sourcePreview,versionPreview);
    }

    @GetMapping("/source-lookup")
    public List<SourceMatch> sourceLookup(HttpServletRequest request, @RequestParam String domain,
            @RequestParam String source, @RequestParam String externalCode) {
        return integration.lookup(actor(request), domain, source, externalCode);
    }

    @GetMapping("/masters/{domain}/{code}/unmerge")
    public MergeRecovery.Plan recoveryPlan(HttpServletRequest request,@PathVariable String domain,@PathVariable String code) {
        return governance.recoveryPlan(actor(request),domain,code);
    }
    @PostMapping("/masters/{domain}/{code}/unmerge")
    public Change requestRecovery(HttpServletRequest request,@PathVariable String domain,@PathVariable String code,
            @RequestBody GovernanceService.RecoveryRequest input) {
        return governance.requestRecovery(actor(request),domain,code,input);
    }

    @GetMapping("/duplicate-groups")
    public CursorItems<DuplicateGroup> duplicateGroups(HttpServletRequest req,@RequestParam String domain,
            @RequestParam(defaultValue="") String after) {
        return governance.duplicateGroups(actor(req),domain,after);
    }

    @GetMapping("/duplicate-groups/{key}")
    public CursorItems<Master> duplicateMembers(HttpServletRequest req,@RequestParam String domain,@PathVariable String key,
            @RequestParam(defaultValue="") String after,@RequestParam(defaultValue="") String anchor) {
        return governance.duplicateMembers(actor(req),domain,key,after,anchor);
    }

    @PostMapping("/match-exclusions")
    public void exclude(HttpServletRequest req,@RequestParam String domain,@RequestBody MatchReview.Pair pair) {
        matches.exclude(actor(req),domain,pair);
    }
    @GetMapping("/match-exclusions")
    public Page<Map<String,Object>> matchHistory(HttpServletRequest req,@RequestParam String domain,@RequestParam(defaultValue="1") int page) {
        return matches.history(actor(req),domain,page);
    }
    @PostMapping("/match-exclusions/{id}/reset")
    public void resetMatch(HttpServletRequest req,@RequestParam String domain,@PathVariable String id,@RequestBody MatchReview.Reset input) {
        matches.reset(actor(req),domain,id,input);
    }

    @GetMapping("/masters/{domain}/{code}/source-keys")
    public Page<SourceKey> sourceKeys(HttpServletRequest request, @PathVariable String domain, @PathVariable String code,
            @RequestParam(defaultValue = "1") int page) {
        return governance.sourceKeys(actor(request), domain, code, page);
    }

    @GetMapping("/masters/{domain}/{code}/versions")
    public GovernanceService.RevisionPage revisions(HttpServletRequest req,@PathVariable String domain,@PathVariable String code,
            @RequestParam(required=false) Integer at,@RequestParam(required=false) Integer before) {
        return governance.revisions(actor(req),domain,code,at,before);
    }
    @GetMapping("/masters/{domain}/{code}/versions/{revision}")
    public Map<String,Object> revision(HttpServletRequest req,@PathVariable String domain,@PathVariable String code,@PathVariable int revision) {
        return governance.snapshot(actor(req),domain,code,revision);
    }
    @GetMapping("/masters/{domain}/{code}/versions/compare")
    public Map<String, Object> compareVersions(HttpServletRequest request, @PathVariable String domain,
            @PathVariable String code, @RequestParam int from, @RequestParam int to) {
        return governance.compareVersions(actor(request), domain, code, from, to);
    }

    @GetMapping("/masters/{domain}/{code}/usages")
    public Page<Usage> usages(HttpServletRequest request, @PathVariable String domain, @PathVariable String code,
                              @RequestParam(defaultValue = "1") int page) {
        return governance.usages(actor(request), domain, code, page);
    }
    @GetMapping("/masters/{domain}/{code}/field-history")
    public FieldHistory.Timeline fieldHistory(HttpServletRequest req,@PathVariable String domain,@PathVariable String code,@RequestParam String field,
                                             @RequestParam int atRevision,@RequestParam(required=false) Integer before) {
        return fields.timeline(actor(req),domain,code,field,atRevision,before);
    }
    @GetMapping("/masters/{domain}/{code}/relation-paths")
    public RelationPaths.Result paths(HttpServletRequest req,@PathVariable String domain,@PathVariable String code,
                                      @RequestParam(defaultValue="INBOUND") String direction,@RequestParam(defaultValue="2") int depth) {
        return relations.trace(actor(req),domain,code,direction,depth);
    }
    @GetMapping("/masters/{domain}/{code}/field-history/{revision}")
    public FieldHistory.Evidence fieldEvidence(HttpServletRequest req,@PathVariable String domain,@PathVariable String code,@PathVariable int revision,
                                              @RequestParam String field) {
        return fields.evidence(actor(req),domain,code,field,revision);
    }

    @GetMapping("/changes")
    public Page<Change> changes(HttpServletRequest request, @RequestParam String domain,
                               @RequestParam(defaultValue = "") String status, @RequestParam(defaultValue = "") String q,
                               @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "ALL") String worklist) {
        return governance.changes(actor(request), domain, status, q, page, worklist);
    }

    @PostMapping("/changes/validate")
    public Validation validate(HttpServletRequest request, @RequestBody Proposal input) {
        return governance.preview(actor(request), input);
    }

    @GetMapping("/changes/{id}/check")
    public Validation checkSaved(HttpServletRequest request, @PathVariable String id, @RequestParam int revision) {
        return governance.checkSaved(actor(request), id, revision);
    }

    @GetMapping("/changes/{id}")
    public Map<String, Object> changeDetail(HttpServletRequest request, @PathVariable String id) {
        return governance.changeDetail(actor(request), id);
    }

    @PostMapping("/changes")
    public Change change(HttpServletRequest request, @RequestBody Proposal input) {
        return governance.create(actor(request), input);
    }

    @PutMapping("/changes/{id}")
    public Change edit(HttpServletRequest request, @PathVariable String id, @RequestParam int revision, @RequestBody Proposal input) {
        return governance.edit(actor(request), id, revision, input);
    }

    @PostMapping("/changes/{id}/{action}")
    public Change transition(HttpServletRequest request, @PathVariable String id, @PathVariable String action, @RequestBody Decision input) {
        return governance.transition(actor(request), id, action, input);
    }

    @GetMapping("/sources")
    public List<Source> sources(HttpServletRequest request) {
        return integration.sources(actor(request));
    }

    @PostMapping("/sources")
    public Source source(HttpServletRequest request, @RequestBody Source input) {
        return integration.source(actor(request), input);
    }
    @GetMapping("/choice-mappings/{domain}/{source}")
    public ChoiceMappings.Catalog choiceMappings(HttpServletRequest request,@PathVariable String domain,@PathVariable String source) {
        return choices.list(actor(request),domain,source);
    }
    @PutMapping("/choice-mappings/{domain}/{source}")
    public ChoiceMappings.Catalog editChoiceMapping(HttpServletRequest request,@PathVariable String domain,@PathVariable String source,
                                                   @RequestBody ChoiceMappings.Edit input) {
        return choices.edit(actor(request),domain,source,input);
    }
    @GetMapping("/choice-mappings/{domain}/{source}/history")
    public Page<ChoiceMappings.Rule> choiceHistory(HttpServletRequest request,@PathVariable String domain,@PathVariable String source,
                                                   @RequestParam(defaultValue="1") int page) {
        return choices.history(actor(request),domain,source,page);
    }

    @PostMapping("/imports")
    public BatchReceipt upload(HttpServletRequest request, @RequestBody BatchInput input) {
        return integration.ingest(actor(request), input, false);
    }

    @PostMapping("/imports/preview")
    public BatchPreview previewImport(HttpServletRequest request, @RequestBody BatchInput input) {
        return integration.preview(actor(request), input);
    }

    @GetMapping("/imports")
    public Page<Map<String, Object>> imports(HttpServletRequest request, @RequestParam String domain,
                                            @RequestParam(defaultValue = "1") int page) {
        return integration.imports(actor(request), domain, page);
    }

    @GetMapping("/imports/{batchId}")
    public List<Map<String, Object>> importRows(HttpServletRequest request, @PathVariable String batchId) {
        return integration.importRows(actor(request), batchId);
    }

    @PostMapping("/integrations/imports")
    public BatchReceipt ingest(HttpServletRequest request, @RequestBody BatchInput input) {
        return integration.ingest(actor(request), input, true);
    }

    @GetMapping("/integrations/feed")
    public Map<String, Object> feed(HttpServletRequest request, @RequestParam String domain,
                                   @RequestParam(defaultValue = "0") long cursor, @RequestParam(defaultValue = "100") int limit) {
        return integration.feed(actor(request), domain, cursor, limit);
    }

    @GetMapping("/audit")
    public List<Map<String, Object>> audit(HttpServletRequest request,
            @RequestParam(defaultValue = "9223372036854775807") long before) {
        return integration.audits(actor(request), before);
    }

    @PostMapping("/integrations/feed/poll")
    public DeliveryService.Delivery poll(HttpServletRequest request,@RequestParam String domain,
            @RequestParam(defaultValue="50") int limit) {
        return delivery.poll(actor(request),domain,limit);
    }

    @PostMapping("/integrations/feed/initial/poll")
    public InitialDelivery.Batch initialBatch(HttpServletRequest request,@RequestParam String domain,@RequestParam(defaultValue="50") int limit) {
        return initial.poll(actor(request),domain,limit);
    }
    @PostMapping("/integrations/feed/initial/receipt")
    public InitialDelivery.Progress initialReceipt(HttpServletRequest request,@RequestParam String domain,@RequestBody DeliveryService.Reply input) {
        return initial.reply(actor(request),domain,input);
    }

    @PostMapping("/integrations/feed/receipt")
    public Map<String,Long> receipt(HttpServletRequest request,@RequestParam String domain,@RequestBody DeliveryService.Reply input) {
        return delivery.reply(actor(request),domain,input);
    }

    @GetMapping("/feed-monitor")
    public Page<Map<String,Object>> feedMonitor(HttpServletRequest request,@RequestParam String domain,@RequestParam(defaultValue="1") int page) {
        return delivery.monitor(actor(request),domain,page);
    }

    @PostMapping("/quality/{domain}/runs")
    public QualityService.Run startQuality(HttpServletRequest req,@PathVariable String domain,@RequestBody QualityService.Start input) {
        return quality.start(actor(req),domain,input);
    }
    @GetMapping("/quality/{domain}/runs")
    public Page<QualityService.Run> qualityRuns(HttpServletRequest req,@PathVariable String domain,@RequestParam(defaultValue="1") int page) {
        return quality.list(actor(req),domain,page);
    }
    @GetMapping("/quality/{domain}/runs/{id}")
    public QualityService.Run qualityRun(HttpServletRequest req,@PathVariable String domain,@PathVariable String id) {
        return quality.detail(actor(req),domain,id);
    }
    @PostMapping("/quality/{domain}/runs/{id}/step")
    public QualityService.Run stepQuality(HttpServletRequest req,@PathVariable String domain,@PathVariable String id,@RequestBody QualityService.Step input) {
        return quality.advance(actor(req),domain,id,input);
    }
    @PostMapping("/quality/{domain}/runs/{id}/cancel")
    public QualityService.Run cancelQuality(HttpServletRequest req,@PathVariable String domain,@PathVariable String id) {
        return quality.cancel(actor(req),domain,id);
    }
    @GetMapping("/quality/{domain}/runs/{id}/gaps")
    public Page<QualityService.Gap> qualityGaps(HttpServletRequest req,@PathVariable String domain,@PathVariable String id,@RequestParam(defaultValue="1") int page) {
        return quality.gaps(actor(req),domain,id,page);
    }
    @PostMapping("/quality/{domain}/runs/{id}/gaps/{code}/repair")
    public Change repairQuality(HttpServletRequest req,@PathVariable String domain,@PathVariable String id,
                                @PathVariable String code,@RequestBody QualityService.Repair input) {
        return quality.repair(actor(req),domain,id,code,input);
    }
    @GetMapping("/quality/{domain}/runs/{id}/gaps/{code}/repairs")
    public Page<QualityService.Attempt> qualityAttempts(HttpServletRequest req,@PathVariable String domain,@PathVariable String id,
                                @PathVariable String code,@RequestParam(defaultValue="1") int page) {
        return quality.attempts(actor(req),domain,id,code,page);
    }

    @PostMapping("/quality/{domain}/runs/{id}/batches/preview")
    public QualityBatches.Preview previewRepairs(HttpServletRequest req,@PathVariable String domain,@PathVariable String id,@RequestBody QualityBatches.Input input) {
        return qualityBatches.preview(actor(req),domain,id,input);
    }
    @PostMapping("/quality/{domain}/runs/{id}/batches")
    public QualityBatches.Detail batchRepairs(HttpServletRequest req,@PathVariable String domain,@PathVariable String id,@RequestBody QualityBatches.Input input) {
        return qualityBatches.create(actor(req),domain,id,input);
    }
    @GetMapping("/quality/{domain}/runs/{id}/batches")
    public Page<QualityBatches.Header> repairBatches(HttpServletRequest req,@PathVariable String domain,@PathVariable String id,
                                                    @RequestParam(defaultValue="1") int page) {
        return qualityBatches.list(actor(req),domain,id,page);
    }
    @GetMapping("/quality/{domain}/runs/{id}/batches/{batch}")
    public QualityBatches.Detail repairBatch(HttpServletRequest req,@PathVariable String domain,@PathVariable String id,@PathVariable String batch) {
        return qualityBatches.detail(actor(req),domain,id,batch);
    }

}
