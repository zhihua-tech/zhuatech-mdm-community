package cn.zhuatech.mdmstandard;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;

/** 上海如静知华信息科技有限公司 · 真实 HTTP 与数据库治理回归。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "mdm.bootstrap-password=Local-test-only-924!", "mdm.addons=INGEST_API,CHANGE_FEED"
})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class GovernanceHttpTest {
    private static final String PASSWORD = "Local-test-only-924!";
    @LocalServerPort
    private int port;
    @Autowired
    private ObjectMapper mapper;
    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private String admin;
    private String steward;
    private String reviewer;
    private String readonly;
    private String ingest;
    private String consumer;
    private String otherSteward;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv().getOrDefault("MDM_TEST_DB_URL",
                "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"));
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("MDM_TEST_DB_USER", "sa"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("MDM_TEST_DB_PASSWORD", ""));
    }

    @BeforeAll
    void accounts() throws Exception {
        admin = login("admin");
        createAccount("steward", "STEWARD", "", "");
        createAccount("reviewer", "REVIEWER", "", "");
        createAccount("reader", "READER", "MATERIAL", "");
        send("POST", "/sources", admin, Map.of("code", "ERP", "title", "ERP"), 200);
        send("POST", "/sources", admin, Map.of("code", "CRM", "title", "CRM"), 200);
        createAccount("ingest", "INGEST", "CUSTOMER", "ERP");
        createAccount("consumer", "CONSUMER", "MATERIAL", "");
        createAccount("other.steward", "STEWARD", "MATERIAL", "");
        steward = login("steward");
        reviewer = login("reviewer");
        readonly = login("reader");
        ingest = login("ingest");
        consumer = login("consumer");
        otherSteward = login("other.steward");
    }

    @Test
    void worklistsFollowOwnershipIndependentReviewAndReturnCycle() throws Exception {
        String list="/changes?domain=MATERIAL&q=WL-";
        var draft=create("MATERIAL","WL-01","CREATE",0,Map.of("NAME","清单物料","UNIT","件"));
        var ownAdmin=send("POST","/changes",admin,proposal("MATERIAL","WL-02","CREATE",0,
                Map.of("NAME","管理员申请","UNIT","件")),200);
        send("POST",path(ownAdmin,"submit"),admin,decision(1),200);
        assertEquals(1,send("GET",list+"&worklist=PREPARE",steward,null,200).path("total").asInt());
        assertEquals(0,send("GET",list+"&worklist=PREPARE",otherSteward,null,200).path("total").asInt());
        send("POST",path(draft,"submit"),admin,decision(1),200);
        assertEquals(0,send("GET",list+"&worklist=REVIEW",admin,null,200).path("total").asInt());
        assertEquals(2,send("GET",list+"&worklist=REVIEW",reviewer,null,200).path("total").asInt());
        assertEquals(2,send("GET",list+"&status=SUBMITTED",admin,null,200).path("total").asInt());
        send("POST",path(draft,"approve"),admin,decision(2),409);
        send("POST",path(draft,"reject"),reviewer,decision(2),200);
        assertEquals(draft.path("id"),send("GET",list+"&worklist=PREPARE&status=REJECTED",steward,null,200)
                .path("items").get(0).path("id"));
        send("POST",path(draft,"submit"),steward,decision(3),200);
        assertEquals(draft.path("id"),send("GET",list+"&worklist=REVIEW",admin,null,200).path("items").get(0).path("id"));
        send("POST",path(draft,"approve"),admin,decision(4),200);
        assertEquals(0,send("GET",list+"&worklist=REVIEW",admin,null,200).path("total").asInt());
        send("GET",list+"&worklist=REVIEW",steward,null,403);
        send("GET",list+"&worklist=PREPARE",reviewer,null,403);
        send("GET",list+"&worklist=REVIEW",readonly,null,403);
        send("GET","/changes?domain=ORG&worklist=PREPARE",otherSteward,null,403);
        send("GET",list+"&worklist=INVALID",admin,null,400);
        send("POST",path(ownAdmin,"approve"),reviewer,decision(2),200);
    }

    @Test
    void createPublishReviseAndCheckHistory() throws Exception {
        var draft = create("MATERIAL", "M1", "CREATE", 0, Map.of("NAME", "转轴", "UNIT", "件"));
        assertEquals(404, status("GET", "/masters/MATERIAL/M1", steward, null));
        submit(draft, "依据已核对");
        var first = send("GET", "/changes?domain=MATERIAL&status=SUBMITTED", reviewer, null, 200).path("items").get(0);
        assertEquals(draft.path("id"), first.path("id"));
        send("POST", path(draft, "approve"), steward, decision(2), 403);
        send("POST", path(draft, "approve"), reviewer, decision(1), 409);
        send("POST", path(draft, "approve"), reviewer, decision(2), 200);
        send("POST", path(draft, "approve"), reviewer, decision(2), 409);
        var revised = create("MATERIAL", "M1", "UPDATE", 1, Map.of("NAME", "转轴 rev2", "UNIT", "套"));
        publish(revised);
        var detail = send("GET", "/masters/MATERIAL/M1", readonly, null, 200);
        assertEquals(2, detail.path("master").path("revision").asInt());
        assertEquals("转轴", detail.path("versions").get(1).path("values").path("NAME").asText());
        var events = send("GET", "/integrations/feed?domain=MATERIAL", consumer, null, 200).path("items");
        int versions = 0;
        for (JsonNode event : events) {
            if ("M1".equals(event.path("code").asText())) {
                versions++;
            }
        }
        assertEquals(2, versions);
    }

    @Test
    void comparesNonAdjacentPublishedRevisionsWithinReadScope() throws Exception {
        String endpoint = "/masters/MATERIAL/HIST-47/versions/compare";
        publish(create("MATERIAL","HIST-47","CREATE",0,Map.of("NAME","轴承","UNIT","件")));
        publish(create("MATERIAL","HIST-47","UPDATE",1,Map.of("NAME","滚子轴承","UNIT","套")));
        publish(create("MATERIAL","HIST-47","RETIRE",2,Map.of()));
        var pair = send("GET",endpoint+"?from=1&to=3",readonly,null,200);
        assertEquals("轴承",pair.path("before").path("values").path("NAME").asText());
        assertEquals("滚子轴承",pair.path("after").path("values").path("NAME").asText());
        assertEquals("RETIRED",pair.path("after").path("status").asText());
        assertEquals("RETIRE",pair.path("after").path("operation").asText());
        assertEquals(1,pair.path("before").path("revision").asInt());
        assertEquals(3,pair.path("after").path("revision").asInt());
        send("GET",endpoint+"?from=1&to=4",readonly,null,404);
        for (String invalid : List.of("?from=3&to=1","?from=2&to=2","?from=0&to=1")) {
            send("GET",endpoint+invalid,readonly,null,400);
        }
        send("GET",endpoint+"?from=1&to=2",null,null,401);
        send("GET",endpoint+"?from=1&to=2",consumer,null,403);
        send("GET","/masters/CUSTOMER/HIST-47/versions/compare?from=1&to=2",readonly,null,403);
    }

    @Test
    void enforcesRoleDomainAndSource() throws Exception {
        send("GET", "/masters?domain=MATERIAL", null, null, 401);
        send("GET", "/masters?domain=ORG", readonly, null, 403);
        send("GET", "/masters?domain=MATERIAL", consumer, null, 403);
        send("GET", "/integrations/feed?domain=CUSTOMER", consumer, null, 403);
        send("GET", "/integrations/feed?domain=MATERIAL", readonly, null, 403);
        send("GET", "/audit", reviewer, null, 403);
        send("POST", "/integrations/imports", ingest,
                batch("CRM", "CUSTOMER", "NO", List.of(row("X1", "X1", "客户", "NAME", "客户"))), 403);
        send("POST", "/changes", readonly, proposal("MATERIAL", "DENIED", "CREATE", 0, Map.of("NAME","拒绝")), 403);
    }

    @Test
    void blocksSelfApprovalAndRecordsRejection() throws Exception {
        var draft = send("POST", "/changes", admin,
                proposal("ORG", "SELF", "CREATE", 0, Map.of("NAME","待退回组织","TYPE","部门")), 200);
        send("POST", path(draft, "submit"), admin, decision(1), 200);
        send("POST", path(draft, "approve"), admin, decision(2), 409);
        send("POST", path(draft, "reject"), reviewer, decision(2), 200);
        send("POST", path(draft, "submit"), admin, decision(3), 200);
        send("POST", path(draft, "approve"), reviewer, decision(4), 200);
        assertEquals("ACTIVE", send("GET", "/masters/ORG/SELF", admin, null, 200).path("master").path("status").asText());
    }

    @Test
    void validatesDictionaryUniqueAndLiveReference() throws Exception {
        var invalid = send("POST", "/changes/validate", steward,
                proposal("MATERIAL","INVALID","CREATE",0,Map.of("UNIT","非法","SUPPLIER","GONE")), 200);
        assertEquals(3, invalid.path("issues").size());
        var supplier = create("SUPPLIER","SUP1","CREATE",0,Map.of("NAME","供应商一","REG_NO","ＲＥＧ-1"));
        publish(supplier);
        send("POST", "/changes", steward,
                proposal("SUPPLIER","SUP2","CREATE",0,Map.of("NAME","供应商二","REG_NO","reg-1")), 422);
        publish(create("MATERIAL","REF1","CREATE",0,Map.of("NAME","引用材料","UNIT","件","SUPPLIER","SUP1")));
        send("POST", "/changes", steward, proposal("SUPPLIER","SUP1","RETIRE",1,Map.of()), 409);
        publish(create("MATERIAL","REF1","RETIRE",1,Map.of()));
        publish(create("SUPPLIER","SUP1","RETIRE",1,Map.of()));
    }

    @Test
    void atomicallyImportsAndReplaysBatchAndMergesSource() throws Exception {
        String lookup = "/source-lookup?domain=CUSTOMER&source=erp&externalCode=ext1";
        var rowOne = row("EXT1","C01","同名客户","REG_NO","R001");
        var invalid = row("EXT2","C02","坏记录","ORG","MISSING");
        send("POST", "/integrations/imports", ingest, batch("ERP","CUSTOMER","B001",List.of(rowOne,invalid)), 422);
        assertEquals(0, send("GET","/changes?domain=CUSTOMER",admin,null,200).path("total").asInt());
        var input = batch("ERP","CUSTOMER","B001",List.of(rowOne));
        var receipt = send("POST", "/integrations/imports", ingest, input, 200);
        var replay = send("POST", "/integrations/imports", ingest, input, 200);
        assertEquals(receipt.path("id"), replay.path("id"));
        assertTrue(replay.path("replay").asBoolean());
        send("POST", "/integrations/imports", ingest,
                batch("ERP","CUSTOMER","B001",List.of(row("EXT3","OTHER","新客户","REG_NO","R003"))), 409);
        String id = receipt.path("changeIds").get(0).asText();
        assertEquals(0, send("GET",lookup,reviewer,null,200).size());
        send("POST", "/changes/"+id+"/submit", admin, decision(1), 200);
        send("POST", "/changes/"+id+"/approve", admin, decision(2), 409);
        send("POST", "/changes/"+id+"/approve", reviewer, decision(2), 200);
        assertEquals("C01",send("GET",lookup,reviewer,null,200).get(0).path("code").asText());
        var candidate = create("CUSTOMER","C02","CREATE",0,Map.of("NAME","同名客户","REG_NO","R002"));
        send("POST", path(candidate,"submit"), steward, Map.of("revision",1), 400);
        publish(candidate);
        var merge = send("POST", "/changes", steward, Map.of("domain","CUSTOMER","code","C02","operation","MERGE",
                "baseRevision",1,"mergeCode","C01","mergeRevision",1,"reason","保留 C02","values",Map.of("NAME","同名客户","REG_NO","R001")), 200);
        publish(merge);
        var detail = send("GET", "/masters/CUSTOMER/C02", admin, null, 200);
        assertEquals("EXT1", detail.path("sources").get(0).path("external_code").asText());
        assertEquals("C02", send("GET","/masters/CUSTOMER/C01",admin,null,200).path("master").path("mergedInto").asText());
        assertEquals("C02",send("GET",lookup,reviewer,null,200).get(0).path("code").asText());
        assertEquals(0,send("GET","/masters/CUSTOMER/C01/source-keys",admin,null,200).path("total").asInt());
        var added = send("POST","/integrations/imports",ingest,
                batch("ERP","CUSTOMER","B002",List.of(row("EXT1","C02","同名客户","REG_NO","R001"))),200);
        assertEquals(1, added.path("changeIds").size());
    }

    @Test
    void paginatesSourceKeysAndScopesExactLookup() throws Exception {
        publish(create("MATERIAL","XW-LARGE","CREATE",0,Map.of("NAME","历史来源物料","UNIT","件")));
        publish(create("MATERIAL","XW-OTHER","CREATE",0,Map.of("NAME","另一来源物料","UNIT","套")));
        String base="/masters/MATERIAL/XW-LARGE";
        var masterId=send("GET",base,readonly,null,200).path("master").path("id").asText();
        var otherId=send("GET","/masters/MATERIAL/XW-OTHER",readonly,null,200).path("master").path("id").asText();
        for (int i=0; i<103; i++) {
            jdbc.update("INSERT INTO mdm_crosswalk VALUES('ERP','MATERIAL',?,?)", "EXT-XW-"+(1000+i), masterId);
        }
        jdbc.update("INSERT INTO mdm_crosswalk VALUES('CRM','MATERIAL','EXT-XW-1102',?)",otherId);
        String lookup="/source-lookup?domain=MATERIAL&externalCode=ext-xw-1102&source=";
        var last=send("GET",base+"/source-keys?page=5",readonly,null,200);
        assertEquals(103,last.path("total").asInt());
        assertEquals(3,last.path("items").size());
        assertEquals("EXT-XW-1100",last.path("items").get(0).path("externalCode").asText());
        assertEquals("EXT-XW-1102",last.path("items").get(2).path("externalCode").asText());
        assertEquals(100,send("GET",base,readonly,null,200).path("sources").size());
        assertEquals(0,send("GET",base+"?sourcePreview=false",readonly,null,200).path("sources").size());
        assertEquals("XW-LARGE",send("GET",lookup+"erp",readonly,null,200).get(0).path("code").asText());
        assertEquals("XW-OTHER",send("GET",lookup+"crm",readonly,null,200).get(0).path("code").asText());
        publish(create("MATERIAL","XW-OTHER","RETIRE",1,Map.of()));
        assertEquals("RETIRED",send("GET",lookup+"CRM",readonly,null,200).get(0).path("status").asText());
        assertEquals(0,send("GET",lookup+"NONE",readonly,null,200).size());
        send("GET",lookup+"ERP",null,null,401);
        send("GET",lookup+"ERP",consumer,null,403);
        send("GET",lookup+"ERP",ingest,null,403);
        send("GET",lookup+"*",readonly,null,400);
        send("GET","/source-lookup?domain=ORG&source=erp&externalCode=X",readonly,null,403);
        send("GET","/masters/ORG/XW-LARGE/source-keys",readonly,null,403);
        send("GET",base+"/source-keys?page=0",readonly,null,400);
        send("GET",base+"/source-keys",consumer,null,403);
    }

    @Test
    void competingPublicationsCannotClaimSameUniqueValue() throws Exception {
        var first = create("SUPPLIER","RACE-A","CREATE",0,Map.of("NAME","并发甲","REG_NO","race"));
        var second = create("SUPPLIER","RACE-B","CREATE",0,Map.of("NAME","并发乙","REG_NO","RACE"));
        submit(first, "校验");
        submit(second, "校验");
        var a = client.sendAsync(request("POST",path(first,"approve"),reviewer,decision(2)), HttpResponse.BodyHandlers.ofString());
        var b = client.sendAsync(request("POST",path(second,"approve"),reviewer,decision(2)), HttpResponse.BodyHandlers.ofString());
        CompletableFuture.allOf(a,b).get();
        assertEquals(List.of(200,422), java.util.stream.Stream.of(a.get().statusCode(),b.get().statusCode()).sorted().toList());
    }

    @Test
    void preventsCyclicOrganisationHierarchy() throws Exception {
        publish(create("ORG", "ROOT", "CREATE", 0, Map.of("NAME", "集团", "TYPE", "公司")));
        publish(create("ORG", "CHILD", "CREATE", 0, Map.of("NAME", "研发", "TYPE", "部门", "PARENT", "ROOT")));
        send("POST", "/changes", steward, proposal("ORG", "ROOT", "UPDATE", 1,
                Map.of("NAME", "集团", "TYPE", "公司", "PARENT", "CHILD")), 422);
        send("POST", "/changes", steward, proposal("ORG", "ROOT", "RETIRE", 1, Map.of()), 409);
    }

    @Test
    void dynamicHierarchyFollowsOnlyPublishedSameDomainParentsAndPagesSiblings() throws Exception {
        String d="SERVICEAREA",root="/hierarchies/"+d;
        var field=Map.of("code","UPPER","title","上级服务区","type","REFERENCE","referenceDomain",d);
        send("POST","/models",admin,Map.of("code",d,"title","服务区域","fields",List.of(field)),200);
        publish(create(d,"EAST","CREATE",0,Map.of("NAME","华东区")));
        publish(create(d,"WEST","CREATE",0,Map.of("NAME","西部区")));
        for(int i=0;i<27;i++) {
            String c="SITE%02d".formatted(i);
            publish(create(d,c,"CREATE",0,Map.of("NAME",c,"UPPER","EAST")));
        }
        var branch=send("GET",root+"?parent=EAST",steward,null,200);
        assertEquals("UPPER",branch.path("field").asText());
        assertEquals(25,branch.path("items").size());
        assertEquals("SITE24",branch.path("nextCursor").asText());
        assertEquals(2,send("GET",root+"?parent=EAST&after=SITE24",reviewer,null,200).path("items").size());
        // 另一域的同步字段也叫 UPPER，但这是业务引用，不是层级子节点。
        send("POST","/models",admin,Map.of("code","SERVICELOC","title","服务点","fields",List.of(
                Map.of("code","UPPER","title","归属服务区","type","REFERENCE","referenceDomain",d))),200);
        publish(create("SERVICELOC","LOC-A","CREATE",0,Map.of("NAME","客户服务台","UPPER","SITE00")));
        var leaf=send("GET",root+"?parent=SITE00",admin,null,200);
        assertEquals(0,leaf.path("items").size());
        assertFalse(send("GET",root+"?parent=EAST",admin,null,200).path("items").get(0).path("hasChildren").asBoolean());
        assertEquals(1,send("GET","/masters/"+d+"/SITE00/usages",admin,null,200).path("total").asInt());
        var proposal=create(d,"SITE26","UPDATE",1,Map.of("NAME","新站区","UPPER","WEST"));
        assertEquals("EAST",send("GET",root+"?parent=SITE26",steward,null,200).path("path").get(0).path("code").asText());
        publish(proposal);
        var path=send("GET",root+"?parent=SITE26",steward,null,200).path("path");
        assertEquals("WEST",path.get(0).path("code").asText());
        assertEquals(2,path.get(1).path("revision").asInt());
        assertTrue(send("GET",root,admin,null,200).path("items").get(0).path("hasChildren").asBoolean());
        send("GET",root,ingest,null,403);
        send("GET",root,readonly,null,403);
        send("GET","/hierarchies/CUSTOMER",admin,null,400);
        send("GET",root+"?parent=UNKNOWN",steward,null,404);
        send("POST","/models",admin,Map.of("code","NOROOT","title","无根测试","fields",List.of(
                Map.of("code","UP","title","上级","type","REFERENCE","referenceDomain","NOROOT","required",true))),400);
    }

    @Test
    void approvalRechecksDescendantDepthWhenChildrenArriveAfterSubmission() throws Exception {
        String d="BRANCHDEPTH",parent="";
        send("POST","/models",admin,Map.of("code",d,"title","深层组织","fields",List.of(
                Map.of("code","UP","title","上级","type","REFERENCE","referenceDomain",d))),200);
        // 通过数据层准备合法的百节点路径；移动、增加下级及最终审批均走公开业务接口。
        for(int i=0;i<100;i++) {
            String c="L"+i,id=UUID.randomUUID().toString();
            var data=i==0?Map.of("NAME",c):Map.of("NAME",c,"UP","L"+(i-1));
            jdbc.update("""
                    INSERT INTO mdm_master(id,domain_code,business_code,display_name,normalized_name,lifecycle,revision,payload_json,updated_at)
                    VALUES(?,?,?,?,?,'ACTIVE',1,?,1)
                    """,id,d,c,c,MdmStore.digest(c),mapper.writeValueAsString(data));
            if(i>0)jdbc.update("INSERT INTO mdm_reference VALUES(?,?,?)",id,"UP",parent);
            parent=id;
        }
        publish(create(d,"MOVE","CREATE",0,Map.of("NAME","待移动节点")));
        var move=create(d,"MOVE","UPDATE",1,Map.of("NAME","待移动节点","UP","L99"));
        submit(move,"提交调级");
        publish(create(d,"LEAF","CREATE",0,Map.of("NAME","新增子站","UP","MOVE")));
        var denied=send("POST",path(move,"approve"),reviewer,decision(2),422);
        assertEquals("UP",denied.path("issues").get(0).path("field").asText());
        var branch=send("GET","/hierarchies/"+d+"?parent=LEAF",admin,null,200);
        assertEquals(2,branch.path("path").size());
        assertEquals("MOVE",branch.path("path").get(0).path("code").asText());
    }

    @Test
    void rejectsInvalidDecimalModelBoundsBeforeActivation() throws Exception {
        for (var field : List.of(
                Map.of("code","RATE","title","比率","type","DECIMAL","minimum","10","maximum","9.999999"),
                Map.of("code","RATE","title","比率","type","DECIMAL","maximum","1.0000001"),
                Map.of("code","RATE","title","比率","type","TEXT","minimum","0"))) {
            send("POST", "/models", admin, Map.of("code","BOUNDSPEC","title","规则验证","fields",List.of(field)), 400);
        }
        var model = Map.of("code","BOUNDSPEC","title","规则验证","fields",List.of(
                Map.of("code","RATE","title","比率","type","DECIMAL","minimum","0.00","maximum","0")));
        send("POST", "/models", steward, model, 403);
        assertEquals("0", send("POST", "/models", admin, model, 200).path("fields").get(0).path("minimum").asText());
        publish(create("BOUNDSPEC","OPTIONAL","CREATE",0,Map.of("NAME","允许留空")));
    }

    @Test
    void enforcesDecimalBoundsInGovernanceAndAtomicImportWithoutRounding() throws Exception {
        String scope = "MEASURE";
        String max = "999999999999999999.999998";
        var field = Map.of("code","QUANTITY","title","计量值","type","DECIMAL","required",true,
                "minimum","-0.000001","maximum",max);
        send("POST", "/models", admin, Map.of("code",scope,"title","计量档案","fields",List.of(field)), 200);
        var upper = Map.of("NAME","上界","QUANTITY",max);
        var low = Map.of("NAME","低于下限","QUANTITY","-0.000002");
        var preview = send("POST","/changes/validate",steward,proposal(scope,"Q-1","CREATE",0,low),200);
        assertEquals("QUANTITY", preview.path("issues").get(0).path("field").asText());
        send("POST","/changes",steward,proposal(scope,"Q-1","CREATE",0,low),422);
        publish(create(scope,"Q-1","CREATE",0,upper));
        assertEquals(max,send("GET","/masters/"+scope+"/Q-1",steward,null,200).path("master").path("values").path("QUANTITY").asText());
        var first = row("B1","Q-2","下界","QUANTITY","-0.000001");
        var second = row("B2","Q-3","超上限","QUANTITY","999999999999999999.999999");
        var input = batch("ERP",scope,"BOUNDS-CHECK",List.of(first,second));
        var report = send("POST","/imports/preview",steward,input,200);
        assertFalse(report.path("ready").asBoolean());
        assertEquals(0,report.path("rows").get(0).path("issues").size());
        assertTrue(report.path("rows").get(1).path("issues").toString().contains("不能大于"));
        send("POST","/imports",steward,input,422);
        assertFalse(send("GET","/imports?domain="+scope,steward,null,200).toString().contains("BOUNDS-CHECK"));
        var receipt = send("POST","/imports",steward,batch("ERP",scope,"BOUNDS-CHECK",List.of(first)),200);
        String url = "/changes/"+receipt.path("changeIds").get(0).asText();
        send("POST",url+"/submit",steward,decision(1),200);
        send("POST",url+"/approve",reviewer,decision(2),200);
        assertEquals("-0.000001",send("GET","/masters/"+scope+"/Q-2",steward,null,200).path("master").path("values").path("QUANTITY").asText());
    }

    @Test
    void supportsCustomModelAndRevokesDisabledSession() throws Exception {
        send("POST","/models",admin,Map.of("code","BRANDS","title","品牌","fields",
                List.of(Map.of("code","COUNTRY","title","地区","type","TEXT","required",true))),200);
        publish(create("BRANDS","B01","CREATE",0,Map.of("NAME","自定义品牌","COUNTRY","CN")));
        createAccount("temporary", "READER", "BRANDS", "");
        String token = login("temporary");
        send("GET","/masters?domain=BRANDS",token,null,200);
        send("PUT","/accounts/temporary/status",admin,Map.of("enabled",false),200);
        send("GET","/session",token,null,401);
        assertTrue(send("GET","/audit",admin,null,200).toString().contains("ACCOUNT_STATUS"));
    }

    @Test
    void previewReportsPhysicalOrderAndBatchUniqueWithoutWriting() throws Exception {
        var data = batch("ERP", "SUPPLIER", "QUALITY-PREVIEW", List.of(
                row("Z-FIRST", "WQ-Z", "批次供应商一", "REG_NO", "PREVIEW-UNI"),
                row("A-NEXT", "WQ-A", "批次供应商二", "REG_NO", "ｐｒｅｖｉｅｗ-ｕｎｉ"),
                row("C-LAST", "WQ-C", "资料不完整", "NAME", "资料不完整")));
        var preview = send("POST", "/imports/preview", steward, data, 200);
        assertFalse(preview.path("ready").asBoolean());
        assertEquals(3, preview.path("rows").size());
        assertEquals(2, preview.path("rows").get(1).path("row").asInt());
        assertTrue(preview.path("rows").get(1).path("issues").toString().contains("本批前序"));
        assertTrue(preview.path("rows").get(2).path("issues").toString().contains("必填"));
        send("POST", "/imports", steward, data, 422);
        assertFalse(send("GET", "/imports?domain=SUPPLIER", steward, null, 200).toString().contains("QUALITY-PREVIEW"));
        assertFalse(send("GET", "/changes?domain=SUPPLIER", steward, null, 200).toString().contains("WQ-Z"));
    }

    @Test
    void malformedCodesReportAllAffectedRowsAndNeverReserveBatch() throws Exception {
        var first = row("CHECK-EXT", "CHECK-A", "预检正常行", "UNIT", "件");
        var data = batch("ERP", "MATERIAL", "FORMAT-CHECK", List.of(first,
                row("错误", "BAD CODE", "两项编码错误", "UNIT", "件"),
                row("check-ext", "CHECK-C", "重复行", "UNIT", "件"),
                row("CHECK-D", "CHECK-D", "后续业务错误", "UNIT", "")));
        var preview = send("POST", "/imports/preview", steward, data, 200);
        assertFalse(preview.path("ready").asBoolean());
        var rows = preview.path("rows");
        assertEquals(4, rows.size());
        assertEquals(0, rows.get(0).path("issues").size());
        assertEquals("EXTERNAL_CODE", rows.get(1).path("issues").get(0).path("field").asText());
        assertEquals("CODE", rows.get(1).path("issues").get(1).path("field").asText());
        assertTrue(rows.get(2).path("issues").toString().contains("重复"));
        assertTrue(rows.get(3).path("issues").toString().contains("必填"));
        send("POST", "/imports", steward, data, 400);
        assertEquals(0, send("GET", "/changes?domain=MATERIAL&q=CHECK-A", steward, null, 200).path("total").asInt());
        var fixed = batch("ERP", "MATERIAL", "FORMAT-CHECK", List.of(first));
        assertFalse(send("POST", "/imports", steward, fixed, 200).path("replay").asBoolean());
        send("POST", "/imports/preview", otherSteward, data, 403);
        send("POST", "/imports/preview", steward, data, 409);
        assertTrue(send("POST", "/imports", steward, fixed, 200).path("replay").asBoolean());
    }

    @Test
    void batchReplayKeepsOrderAndPreventsOtherOwnerOrPendingImport() throws Exception {
        var rows = List.of(row("Z-FIRST", "RQ-Z", "重放一", "UNIT", "件"),
                row("A-NEXT", "RQ-A", "重放二", "UNIT", "件"));
        var data = batch("ERP", "MATERIAL", "REPLAY-ORDER", rows);
        assertTrue(send("POST", "/imports/preview", steward, data, 200).path("ready").asBoolean());
        var receipt = send("POST", "/imports", steward, data, 200);
        assertTrue(send("POST", "/imports/preview", steward, data, 200).path("replay").asBoolean());
        assertEquals(receipt.path("changeIds"), send("POST", "/imports", steward, data, 200).path("changeIds"));
        send("POST", "/imports/preview", otherSteward, data, 403);
        send("GET", "/imports/" + receipt.path("id").asText(), otherSteward, null, 404);
        var again = batch("ERP", "MATERIAL", "PENDING-DUP", List.of(rows.getFirst()));
        assertFalse(send("POST", "/imports/preview", steward, again, 200).path("ready").asBoolean());
        send("POST", "/imports", steward, again, 409);
        String change = "/changes/" + receipt.path("changeIds").get(0).asText();
        assertEquals(receipt.path("id"), send("GET", change, steward, null, 200).path("sources").get(0).path("batch_id"));
        send("POST", change + "/cancel", steward, decision(1), 200);
        assertTrue(send("POST", "/imports/preview", steward, again, 200).path("ready").asBoolean());
    }

    @Test
    void changeTraceRespectsVisibilityAndKeepsOriginalBaseAndHistory() throws Exception {
        publish(create("MATERIAL", "TRACE", "CREATE", 0, Map.of("NAME", "原始名称", "UNIT", "件")));
        var update = create("MATERIAL", "TRACE", "UPDATE", 1, Map.of("NAME", "更新名称", "UNIT", "套"));
        String path = "/changes/" + update.path("id").asText();
        send("GET", path, null, null, 401);
        send("GET", path, readonly, null, 403);
        send("GET", path, otherSteward, null, 404);
        send("GET", path, reviewer, null, 404);
        publish(update);
        publish(create("MATERIAL", "TRACE", "UPDATE", 2, Map.of("NAME", "后续名称", "UNIT", "套")));
        var trace = send("GET", path, reviewer, null, 200);
        assertEquals("原始名称", trace.path("base").path("NAME").asText());
        assertEquals("后续名称", trace.path("current").path("values").path("NAME").asText());
        assertEquals(2, trace.path("published").get(0).path("revision").asInt());
        assertEquals("CHANGE_PUBLISHED", trace.path("history").get(0).path("action_code").asText());
        assertEquals("核对通过", trace.path("history").get(1).path("detail").asText());
    }

    @Test
    void backlinksOnlyShowActiveReferencesInReadableDomains() throws Exception {
        publish(create("SUPPLIER", "USAGE-SUP", "CREATE", 0, Map.of("NAME", "反查供应商", "REG_NO", "USAGE-REG")));
        publish(create("MATERIAL", "USAGE-MAT", "CREATE", 0,
                Map.of("NAME", "反查物料", "UNIT", "件", "SUPPLIER", "USAGE-SUP")));
        String path = "/masters/SUPPLIER/USAGE-SUP/usages";
        var usage = send("GET", path, admin, null, 200);
        assertEquals(1, usage.path("total").asInt());
        assertEquals("MATERIAL", usage.path("items").get(0).path("domain").asText());
        assertEquals("USAGE-MAT", usage.path("items").get(0).path("code").asText());
        send("GET", path, readonly, null, 403);
        createAccount("supplier.reader", "READER", "SUPPLIER", "");
        String restricted = login("supplier.reader");
        assertEquals(0, send("GET", path, restricted, null, 200).path("total").asInt());
        publish(create("MATERIAL", "USAGE-MAT", "RETIRE", 1, Map.of()));
        assertEquals(0, send("GET", path, admin, null, 200).path("total").asInt());
    }

    @Test
    void scopedSameNameCandidatesLeadToReviewedFieldSelection() throws Exception {
        var retained = Map.of("NAME","候选核对件","UNIT","件","SPEC","原规格");
        var incoming = Map.of("NAME","候选核对件","UNIT","套");
        publish(create("MATERIAL","PAIR-A","CREATE",0,retained));
        publish(create("MATERIAL","PAIR-B","CREATE",0,incoming));
        publish(create("SUPPLIER","PAIR-C","CREATE",0,Map.of("NAME","候选核对件","REG_NO","PAIR-C")));
        var list=send("GET","/masters/MATERIAL/PAIR-A",readonly,null,200).path("sameNameCandidates");
        assertEquals(1,list.size());
        assertEquals("PAIR-B",list.get(0).path("code").asText());
        assertEquals(1,list.get(0).path("revision").asInt());
        assertFalse(list.get(0).has("values"));
        send("GET","/masters/SUPPLIER/PAIR-C",readonly,null,403);
        var merged = Map.of("NAME","候选核对件","UNIT","套","SPEC","修订规格");
        var input = new java.util.HashMap<>(proposal("MATERIAL","PAIR-A","MERGE",1,merged));
        input.put("mergeCode","PAIR-B");
        input.put("mergeRevision",1);
        send("POST","/changes",readonly,input,403);
        var draft=send("POST","/changes",steward,input,200);
        assertEquals("件",send("GET","/masters/MATERIAL/PAIR-A",readonly,null,200).path("master").path("values").path("UNIT").asText());
        publish(draft);
        var detail=send("GET","/masters/MATERIAL/PAIR-A",readonly,null,200);
        assertEquals(0,detail.path("sameNameCandidates").size());
        assertEquals("修订规格",detail.path("master").path("values").path("SPEC").asText());
        assertEquals("套",detail.path("master").path("values").path("UNIT").asText());
        assertEquals("PAIR-A",send("GET","/masters/MATERIAL/PAIR-B",readonly,null,200).path("master").path("mergedInto").asText());
    }

    @Test
    void mergeReviewKeepsBothBaselinesAndRequiresResubmissionAfterSourceUpdate() throws Exception {
        String target = "REVIEW-KEEP";
        String source = "REVIEW-FROM";
        var values = Map.of("NAME", "止回阀", "UNIT", "件");
        publish(create("MATERIAL", target, "CREATE", 0, values));
        publish(create("MATERIAL", source, "CREATE", 0, Map.of("NAME", "单向阀", "UNIT", "件")));
        var input = new java.util.HashMap<>(proposal("MATERIAL", target, "MERGE", 1, values));
        input.put("mergeCode", source);
        input.put("mergeRevision", 1);
        var draft = send("POST", "/changes", steward, input, 200);
        String url = "/changes/" + draft.path("id").asText();
        submit(draft, "核实编码");
        publish(create("MATERIAL", source, "UPDATE", 1, Map.of("NAME", "不锈钢单向阀", "UNIT", "件")));
        var detail = send("GET", url, reviewer, null, 200);
        assertEquals("单向阀", detail.path("mergeBase").path("NAME").asText());
        assertEquals("不锈钢单向阀", detail.path("mergeCurrent").path("values").path("NAME").asText());
        assertEquals(2, detail.path("mergeCurrent").path("revision").asInt());
        assertEquals(1, detail.path("current").path("revision").asInt());
        send("GET", url, otherSteward, null, 404);
        send("POST", url + "/approve", reviewer, decision(2), 409);
        send("POST", url + "/reject", reviewer, decision(2), 200);
        input.put("mergeRevision", 2);
        send("PUT", url + "?revision=3", steward, input, 200);
        send("POST", url + "/submit", steward, decision(4), 200);
        send("POST", url + "/approve", reviewer, decision(5), 200);
        var history = send("GET", "/masters/MATERIAL/" + source, readonly, null, 200).path("versions");
        assertEquals(target, history.get(0).path("mergedInto").asText());
        assertEquals("MERGED", history.get(0).path("status").asText());
        assertFalse(history.get(1).has("mergedInto"));
        var active = send("GET", "/masters/MATERIAL/" + target, readonly, null, 200).path("versions").get(0);
        assertFalse(active.has("mergedInto"));
    }

    @Test
    void mergeRetainsFullSixtyFourCharacterBusinessCodeInDirectoryAndFeed() throws Exception {
        String target = "M-" + "X".repeat(62);
        publish(create("MATERIAL", target, "CREATE", 0, Map.of("NAME", "长编码保留物料", "UNIT", "件")));
        publish(create("MATERIAL", "LONG-MERGE-FROM", "CREATE", 0, Map.of("NAME", "待合并物料", "UNIT", "件")));
        var merge = send("POST", "/changes", steward, Map.of("domain", "MATERIAL", "code", target,
                "operation", "MERGE", "baseRevision", 1, "mergeCode", "LONG-MERGE-FROM", "mergeRevision", 1,
                "reason", "验证完整长业务编码", "values", Map.of("NAME", "长编码保留物料", "UNIT", "件")), 200);
        publish(merge);
        var source = send("GET", "/masters/MATERIAL/LONG-MERGE-FROM", readonly, null, 200).path("master");
        assertEquals("MERGED", source.path("status").asText());
        assertEquals(target, source.path("mergedInto").asText());
        var feed = send("GET", "/integrations/feed?domain=MATERIAL&limit=200", consumer, null, 200).path("items");
        boolean intact = false;
        for (JsonNode event : feed) {
            if ("MERGED".equals(event.path("status").asText()) && "LONG-MERGE-FROM".equals(event.path("code").asText())) {
                intact = target.equals(event.path("mergedInto").asText());
            }
        }
        assertTrue(intact);
    }

    @Test
    void changeQueryMatchesLiteralCodeOrIdWithoutBypassingVisibility() throws Exception {
        var one = create("MATERIAL", "FILTER_01", "CREATE", 0, Map.of("NAME", "查询样例一", "UNIT", "件"));
        create("MATERIAL", "FILTERX01", "CREATE", 0, Map.of("NAME", "查询样例二", "UNIT", "件"));
        assertEquals(1, send("GET", "/changes?domain=MATERIAL&q=filter_01", steward, null, 200).path("total").asInt());
        assertEquals(0, send("GET", "/changes?domain=MATERIAL&q=%25", steward, null, 200).path("total").asInt());
        String url = "/changes?domain=MATERIAL&q=" + one.path("id").asText();
        assertEquals(1, send("GET", url, admin, null, 200).path("total").asInt());
        assertEquals(0, send("GET", url, reviewer, null, 200).path("total").asInt());
        assertEquals(0, send("GET", url, otherSteward, null, 200).path("total").asInt());
        submit(one, "确认查询范围");
        assertEquals(1, send("GET", url, reviewer, null, 200).path("total").asInt());
        send("POST", path(one, "reject"), reviewer, decision(2), 200);
    }

    @Test
    void verifiesIdentityBeforeLinkingAndKeepsNormalImportGuard() throws Exception {
        publish(create("SUPPLIER", "LINK-CHECK", "CREATE", 0, Map.of("NAME", "关联核验供应商", "REG_NO", "LINK-CHECK-REG")));
        var aligned = row("CHECK-X", "LINK-CHECK", "关联核验供应商", "REG_NO", "LINK-CHECK-REG");
        var ordinary = batch("CRM", "SUPPLIER", "CHECK-1", List.of(aligned));
        assertFalse(send("POST", "/imports/preview", steward, ordinary, 200).path("ready").asBoolean());
        send("POST", "/imports", steward, ordinary, 409);
        var bad = row("CHECK-X", "LINK-CHECK", "关联核验供应商", "REG_NO", "WRONG");
        var mismatch = linkBatch("SUPPLIER", "CHECK-2", bad);
        var check = send("POST", "/imports/preview", steward, mismatch, 200);
        assertFalse(check.path("ready").asBoolean());
        assertEquals("REG_NO", check.path("rows").get(0).path("issues").get(0).path("field").asText());
        send("POST", "/imports", steward, mismatch, 422);
        var nameOnly = linkBatch("SUPPLIER", "CHECK-3", row("CHECK-X", "LINK-CHECK", "关联核验供应商", "NAME", "关联核验供应商"));
        assertTrue(send("POST", "/imports/preview", steward, nameOnly, 200).toString().contains("同名不能作为关联依据"));
        send("POST", "/integrations/imports", ingest, Map.of("domain", "CUSTOMER", "source", "ERP", "batchKey", "CHECK-MACHINE",
                "linkExisting", true, "rows", List.of(row("CHECK-X", "LINK-CHECK", "接入测试", "NAME", "接入测试"))), 403);
    }

    @Test
    void publishesApprovedSourceMappingWithoutOverwritingAttributes() throws Exception {
        var golden = Map.of("NAME", "黄金供应商名称", "REG_NO", "LINK-OK-REG", "COUNTRY", "CN");
        publish(create("SUPPLIER", "LINK-OK", "CREATE", 0, golden));
        var data = linkBatch("SUPPLIER", "LINK-GOOD", Map.of("externalCode", "EX-LINK", "businessCode", "LINK-OK",
                "values", Map.of("NAME", "来源中的别名", "REG_NO", "ｌｉｎｋ-ｏｋ-ｒｅｇ", "COUNTRY", "OTHER")));
        String masterPath = "/masters/SUPPLIER/LINK-OK";
        var before = send("GET", masterPath, admin, null, 200);
        var preview = send("POST", "/imports/preview", steward, data, 200);
        assertTrue(preview.path("ready").asBoolean());
        assertEquals("LINK_SOURCE", preview.path("rows").get(0).path("operation").asText());
        assertEquals(before, send("GET", masterPath, admin, null, 200));
        var receipt = send("POST", "/imports", steward, data, 200);
        String draftPath = "/changes/" + receipt.path("changeIds").get(0).asText();
        assertEquals(before, send("GET", masterPath, admin, null, 200));
        send("POST", "/changes", steward, proposal("SUPPLIER", "LINK-OK", "LINK_SOURCE", 1, golden), 400);
        send("PUT", draftPath + "?revision=1", steward, proposal("SUPPLIER", "LINK-OK", "LINK_SOURCE", 1, golden), 409);
        send("POST", draftPath + "/submit", steward, Map.of("revision", 1), 400);
        send("POST", draftPath + "/submit", steward, decision(1), 200);
        var review = send("GET", draftPath, reviewer, null, 200);
        assertEquals("来源中的别名", review.path("sourceEvidence").path("NAME").asText());
        assertFalse(review.path("sourceEvidence").has("COUNTRY"));
        send("POST", draftPath + "/approve", reviewer, decision(2), 200);
        var after = send("GET", masterPath, admin, null, 200);
        assertEquals(before.path("master").path("id"), after.path("master").path("id"));
        assertEquals(before.path("master").path("values"), after.path("master").path("values"));
        assertEquals(2, after.path("master").path("revision").asInt());
        assertEquals("EX-LINK", after.path("sources").get(0).path("external_code").asText());
        assertTrue(send("POST", "/imports", steward, data, 200).path("replay").asBoolean());
        var defaultMode = batch("CRM", "SUPPLIER", "LINK-GOOD", List.of(row("EX-LINK", "LINK-OK", "来源中的别名", "REG_NO", "LINK-OK-REG")));
        send("POST", "/imports", steward, defaultMode, 409);
        var rebound = linkBatch("SUPPLIER", "LINK-REPEAT", row("EX-LINK", "LINK-OK", "来源中的别名", "REG_NO", "LINK-OK-REG"));
        send("POST", "/imports", steward, rebound, 409);
    }

    @Test
    void evolvesModelWithImpactGateAndPreservesHistoricalContracts() throws Exception {
        String d="EQUIPMODEL",root="/models/"+d;
        var field=Map.of("code","SERIAL","title","编号","type","TEXT");
        var v1=Map.of("code",d,"title","设备台账","fields",List.of(field));
        assertEquals(1,send("POST","/models",admin,v1,200).path("version").asInt());
        var original=create(d,"PUMP","CREATE",0,Map.of("NAME","水泵"));
        publish(original);
        var waiting=create(d,"OTHER","CREATE",0,Map.of("NAME","待审设备"));
        var serial=Map.of("code","SERIAL","title","序列号","type","TEXT","required",true);
        var level=Map.of("code","LEVEL","title","级别","type","CHOICE","choices",List.of("A","B"));
        var v2=Map.of("code",d,"title","设备台账","version",1,"fields",List.of(serial,level));
        var body=Map.of("model",v2,"reason","规范设备编码并增加级别");
        send("PUT",root+"/draft",steward,body,403);
        String token=send("PUT",root+"/draft",admin,body,200).path("token").asText();
        send("PUT",root+"/draft",admin,body,409);
        String key="?token="+token;
        send("POST",root+"/publish?token=obsolete",admin,Map.of(),409);
        var report=send("GET",root+"/impact"+key,admin,null,200);
        assertEquals(1,report.path("incompatible").asInt());
        assertEquals(1,report.path("openChanges").asInt());
        assertTrue(report.path("records").get(0).asText().contains("PUMP：SERIAL"));
        var affected=send("GET",root+"/impact/records"+key,admin,null,200);
        assertEquals("PUMP",affected.path("items").get(0).path("code").asText());
        assertEquals("SERIAL",affected.path("items").get(0).path("issues").get(0).path("field").asText());
        assertEquals(waiting.path("id"),send("GET",root+"/impact/changes"+key,admin,null,200)
                .path("items").get(0).path("id"));
        send("GET",root+"/impact/records"+key,steward,null,403);
        send("GET",root+"/impact/changes"+key,readonly,null,403);
        send("POST",root+"/publish"+key,admin,Map.of(),409);
        send("POST",path(waiting,"cancel"),steward,decision(1),200);
        publish(create(d,"PUMP","UPDATE",1,Map.of("NAME","水泵","SERIAL","S1")));
        assertEquals(0,send("GET",root+"/impact"+key,admin,null,200).path("incompatible").asInt());
        assertEquals(0,send("GET",root+"/impact/records"+key,admin,null,200).path("items").size());
        assertEquals(0,send("GET",root+"/impact/changes"+key,admin,null,200).path("total").asInt());
        // 预检后新起的草稿也必须阻断发布。
        var late=create(d,"LATE","CREATE",0,Map.of("NAME","晚到档案"));
        send("POST",root+"/publish"+key,admin,Map.of(),409);
        send("POST",path(late,"cancel"),steward,decision(1),200);
        assertEquals(2,send("POST",root+"/publish"+key,admin,Map.of(),200).path("version").asInt());
        send("POST",root+"/publish"+key,admin,Map.of(),409);
        assertEquals(2,send("GET",root+"/versions",admin,null,200).size());
        send("GET",root+"/impact/records"+key,admin,null,409);
        assertEquals("编号",send("GET",root+"/versions/1",steward,null,200).path("fields").get(0).path("title").asText());
        send("GET",root+"/versions/1",readonly,null,403);
        send("GET","/models/MATERIAL/versions/1",consumer,null,200);
        send("GET",root+"/versions/1",consumer,null,403);
        assertEquals(1,send("GET","/changes/"+original.path("id").asText(),admin,null,200).path("model").path("version").asInt());
        send("POST","/changes",steward,proposal(d,"INVALID","CREATE",0,Map.of("NAME","缺编号")),422);
        var imports=new java.util.HashMap<String,Object>(batch("ERP",d,"EQ-B2",List.of(row("ERP-S2","PUMP2","新水泵","SERIAL","S2"))));
        imports.put("modelVersion",1);
        send("POST","/imports/preview",steward,imports,409);
        imports.put("modelVersion",2);
        var receipt=send("POST","/imports",steward,imports,200);
        assertEquals(2,send("GET","/changes/"+receipt.path("changeIds").get(0).asText(),admin,null,200).path("change").path("modelVersion").asInt());
        publish(create(d,"PUMP","UPDATE",2,Map.of("NAME","水泵","SERIAL","S1","LEVEL","A")));
        var pair=send("GET","/masters/"+d+"/PUMP/versions/compare?from=1&to=3",admin,null,200);
        assertEquals(1,pair.path("beforeModel").path("version").asInt());
        assertEquals(2,pair.path("afterModel").path("version").asInt());
        assertEquals(2,send("GET","/integrations/feed?domain="+d,admin,null,200).path("items").get(2).path("modelVersion").asInt());
        var invalid=Map.of("code",d,"title","设备","version",2,"fields",List.of(level));
        send("PUT",root+"/draft",admin,Map.of("model",invalid,"reason","删除字段"),400);
        var v3=Map.of("code",d,"title","设备","version",2,"fields",List.of(serial,level));
        String discarded=send("PUT",root+"/draft",admin,Map.of("model",v3,"reason","调整名称"),200).path("token").asText();
        send("POST",root+"/discard?token="+discarded,admin,Map.of(),200);
        assertEquals(2,send("GET",root+"/versions",admin,null,200).size());
    }

    @Test
    void checksSavedProposalWithoutWritingAndHonorsVisibilityAndVersions() throws Exception {
        var draft=create("MATERIAL","SAVED-CHECK","CREATE",0,Map.of("NAME","复核物料","UNIT","件"));
        String url="/changes/"+draft.path("id").asText()+"/check?revision=";
        assertEquals("件",send("GET",url+"1",steward,null,200).path("values").path("UNIT").asText());
        send("GET",url+"1",reviewer,null,404);
        send("GET",url+"1",otherSteward,null,404);
        send("GET",url+"1",readonly,null,403);
        var other=create("MATERIAL","SAVED-CHECK","CREATE",0,Map.of("NAME","另一个申请","UNIT","套"));
        submit(draft,"已核对");
        send("GET",url+"1",steward,null,409);
        send("GET",url+"2",reviewer,null,200);
        publish(other);
        send("GET",url+"2",reviewer,null,409);
        send("POST",path(draft,"approve"),reviewer,decision(2),409);
        send("POST",path(draft,"reject"),reviewer,decision(2),200);
        send("POST",path(draft,"cancel"),steward,decision(3),200);
        send("GET",url+"4",steward,null,409);
    }

    @Test
    void refusesLinkApprovalWhenGoldenRecordChangesWhileWaiting() throws Exception {
        var golden = Map.of("NAME", "关联并发样例", "REG_NO", "LINK-STALE-REG");
        publish(create("SUPPLIER", "LINK-STALE", "CREATE", 0, golden));
        var attachment = row("EX-STALE", "LINK-STALE", "关联并发样例", "REG_NO", "LINK-STALE-REG");
        var receipt = send("POST", "/imports", steward, linkBatch("SUPPLIER", "LINK-STALE-1", attachment), 200);
        String path = "/changes/" + receipt.path("changeIds").get(0).asText();
        send("POST", path + "/submit", steward, decision(1), 200);
        assertEquals(golden.get("NAME"),send("GET",path+"/check?revision=2",reviewer,null,200).path("values").path("NAME").asText());
        publish(create("SUPPLIER", "LINK-STALE", "UPDATE", 1, Map.of("NAME", "新的黄金名称", "REG_NO", "LINK-STALE-REG")));
        send("GET",path+"/check?revision=2",reviewer,null,409);
        send("POST", path + "/approve", reviewer, decision(2), 409);
        var master = send("GET", "/masters/SUPPLIER/LINK-STALE", admin, null, 200);
        assertEquals(0, master.path("sources").size());
        send("POST", path + "/cancel", steward, decision(2), 200);
        assertTrue(send("POST", "/imports/preview", steward, linkBatch("SUPPLIER", "LINK-STALE-2", attachment), 200)
                .path("ready").asBoolean());
    }

    @Test
    void protectsAuthoritativeFieldsAcrossTwoSourcesAndPublishedHistory() throws Exception {
        String d="SOURCEPOLICY";
        var unique=Map.of("code","SERIAL","title","设备编号","type","TEXT","unique",true,"required",true);
        var field=Map.of("code","LIMIT","title","额定值","type","DECIMAL","authoritySource","ERP");
        send("POST","/models",admin,Map.of("code",d,"title","设备","fields",List.of(unique,
                Map.of("code","LIMIT","title","额定值","type","DECIMAL","authoritySource","UNKNOWN"))),400);
        send("POST","/models",admin,Map.of("code",d,"title","设备","fields",List.of(unique,field)),200);
        var orig=Map.of("externalCode","E1","businessCode","P01","values",Map.of("NAME","泵","SERIAL","S1","LIMIT","50"));
        var imported=send("POST","/imports",steward,batch("ERP",d,"ERP1",List.of(orig)),200);
        String first="/changes/"+imported.path("changeIds").get(0).asText();
        publish(send("GET",first,steward,null,200).path("change"));
        var link=linkBatch(d,"LINK",row("C1","P01","泵","SERIAL","S1"));
        var linked=send("POST","/imports",steward,link,200);
        publish(send("GET","/changes/"+linked.path("changeIds").get(0).asText(),steward,null,200).path("change"));
        var update=Map.of("externalCode","C1","businessCode","P01","values",Map.of("NAME","新名称","SERIAL","S1","limit","999"));
        var batch=batch("CRM",d,"CRM1",List.of(update));
        var preview=send("POST","/imports/preview",steward,batch,200);
        assertTrue(preview.path("ready").asBoolean());
        assertEquals("WARNING",preview.path("rows").get(0).path("issues").get(0).path("severity").asText());
        String change="/changes/"+send("POST","/imports",steward,batch,200).path("changeIds").get(0).asText();
        var detail=send("GET",change,steward,null,200);
        var trace=detail.path("authorityDecisions").get(0);
        assertEquals("999",trace.path("incoming").asText());
        assertEquals("KEEP_NON_AUTHORITY",trace.path("action").asText());
        assertEquals("50",detail.path("change").path("values").path("LIMIT").asText());
        send("PUT",change+"?revision=1",steward,proposal(d,"P01","UPDATE",2,Map.of("NAME","改写")),409);
        publish(detail.path("change"));
        var result=send("GET","/masters/"+d+"/P01",admin,null,200).path("master").path("values");
        assertEquals("新名称",result.path("NAME").asText());
        assertEquals("50",result.path("LIMIT").asText());
        var omission=batch("ERP",d,"OMIT",List.of(row("E1","P01","泵","SERIAL","S1")));
        var omit=send("GET","/changes/"+send("POST","/imports",steward,omission,200).path("changeIds").get(0).asText(),steward,null,200);
        assertEquals("KEEP_ABSENT",omit.path("authorityDecisions").get(0).path("action").asText());
        assertEquals("50",omit.path("change").path("values").path("LIMIT").asText());
        publish(omit.path("change"));
        var changed=Map.of("code","LIMIT","title","额定值","type","DECIMAL","authoritySource","CRM");
        var next=Map.of("code",d,"title","设备","version",1,"fields",List.of(unique,changed));
        var token=send("PUT","/models/"+d+"/draft",admin,Map.of("model",next,"reason","改由CRM维护"),200).path("token").asText();
        send("POST","/models/"+d+"/publish?token="+token,admin,Map.of(),200);
        assertEquals(trace,send("GET",change,reviewer,null,200).path("authorityDecisions").get(0));
        var clear=Map.of("externalCode","C1","businessCode","P01","values",Map.of("NAME","新名称","SERIAL","S1","LIMIT",""));
        var clearing=send("POST","/imports",steward,batch("CRM",d,"CLEAR",List.of(clear)),200);
        var approved=send("GET","/changes/"+clearing.path("changeIds").get(0).asText(),steward,null,200);
        assertEquals("ACCEPT",approved.path("authorityDecisions").get(0).path("action").asText());
        publish(approved.path("change"));
        var events=send("GET","/integrations/feed?domain="+d+"&cursor=0",admin,null,200).path("items");
        assertFalse(events.get(events.size()-1).path("values").has("LIMIT"));
        assertEquals(2,events.get(events.size()-1).path("modelVersion").asInt());
    }

    private JsonNode stageImport(Map<String,Object> input) throws Exception {
        String id=send("POST","/imports",steward,input,200).path("changeIds").get(0).asText();
        return send("GET","/changes/"+id,steward,null,200);
    }

    private Map<String,Object> capacityBatch(String d,String source,String key,String value) {
        var attrs=new java.util.HashMap<>(Map.of("NAME","泵","SERIAL","S1"));
        if(value!=null) {
            attrs.put("CAP",value);
        }
        return batch(source,d,key,List.of(Map.of("externalCode",source+"-1","businessCode","P","values",attrs)));
    }

    @Test
    void rankedSourcesRememberApprovedReserveAndPublishFallbackWithFrozenTrace() throws Exception {
        String d="RANKEDPUMP";
        var serial=Map.of("code","SERIAL","title","序列号","type","TEXT","unique",true);
        var cap=Map.of("code","CAP","title","流量","type","DECIMAL","minimum","0","authoritySource","ERP","fallbackSources",List.of("CRM"));
        send("POST","/models",admin,Map.of("code",d,"title","设备","fields",List.of(serial,cap)),200);
        publish(stageImport(capacityBatch(d,"ERP","ERP1","50")).path("change"));
        publish(stageImport(linkBatch(d,"JOIN",row("CRM-1","P","泵","SERIAL","S1"))).path("change"));
        var invalid=capacityBatch(d,"CRM","CRM1","-1");
        assertFalse(send("POST","/imports/preview",steward,invalid,200).path("ready").asBoolean());
        send("POST","/imports",steward,invalid,422);
        var reserve=stageImport(capacityBatch(d,"CRM","CRM1","40"));
        assertEquals("50",reserve.path("change").path("values").path("CAP").asText());
        var formerly=reserve.path("authorityDecisions").get(0);
        assertEquals("ERP",formerly.path("winner").asText());
        assertEquals("40",formerly.path("candidates").path("CRM").path("value").asText());
        var pending=stageImport(capacityBatch(d,"ERP","DONTUSE",""));
        assertTrue(pending.path("change").path("values").path("CAP").isMissingNode());
        send("POST",path(pending.path("change"),"cancel"),steward,decision(1),200);
        publish(reserve.path("change"));
        var omit=stageImport(capacityBatch(d,"ERP","OMIT",null));
        assertEquals("50",omit.path("change").path("values").path("CAP").asText());
        publish(omit.path("change"));
        var rename=create(d,"P","UPDATE",4,Map.of("NAME","改名循环泵","SERIAL","S1","CAP","50"));
        publish(rename);
        assertEquals("CARRIED",send("GET","/changes/"+rename.path("id").asText(),reviewer,null,200).path("authorityDecisions").get(0).path("action").asText());
        var clear=capacityBatch(d,"ERP","WITHDRAW","");
        assertTrue(send("POST","/imports/preview",steward,clear,200).path("rows").get(0).path("issues").get(0).path("message").asText().contains("CRM"));
        var fallback=stageImport(clear);
        var decision=fallback.path("authorityDecisions").get(0);
        assertEquals("FALLBACK",decision.path("action").asText());
        assertEquals("CRM1",decision.path("candidates").path("CRM").path("batchKey").asText());
        publish(fallback.path("change"));
        var evidence=send("GET","/masters/"+d+"/P/field-history/6?field=CAP",reviewer,null,200);
        assertEquals("ERP",evidence.path("batchSource").asText());
        assertEquals("CRM",evidence.path("winningSource").asText());
        assertEquals("40",evidence.path("winningObservation").path("value").asText());
        assertEquals("CRM1",evidence.path("winningObservation").path("batchKey").asText());
        assertTrue(evidence.path("supplied").asBoolean());
        assertTrue(send("POST","/imports",steward,clear,200).path("replay").asBoolean());
        assertEquals("40",send("GET","/masters/"+d+"/P",admin,null,200).path("master").path("values").path("CAP").asText());
        var events=send("GET","/integrations/feed?domain="+d,admin,null,200).path("items");
        assertEquals("40",events.get(events.size()-1).path("values").path("CAP").asText());
        var returned=stageImport(capacityBatch(d,"ERP","RESUME","60"));
        publish(returned.path("change"));
        assertEquals("ERP",returned.path("authorityDecisions").get(0).path("winner").asText());
        assertEquals(formerly,send("GET","/changes/"+reserve.path("change").path("id").asText(),reviewer,null,200).path("authorityDecisions").get(0));
        publish(create(d,"P","UPDATE",7,Map.of("NAME","泵","SERIAL","S1","CAP","55")));
        var manual=stageImport(capacityBatch(d,"CRM","AFTERMANUAL","45"));
        assertEquals("KEEP_BASELINE",manual.path("authorityDecisions").get(0).path("action").asText());
        assertEquals("55",manual.path("change").path("values").path("CAP").asText());
    }

    @Test
    void validatesRankListAndPreservesFallbackOrderInModelHistory() throws Exception {
        String d="RANKMODEL";
        var f=new java.util.HashMap<String,Object>(Map.of("code","ATTR","title","属性","type","TEXT","authoritySource","ERP"));
        var model=Map.of("code",d,"title","排序模型","fields",List.of(f));
        for(var invalid:List.of(List.of("erp"),List.of("CRM","crm"),List.of("NO-SOURCE"),List.of("A","B","C","D","E"))) {
            f.put("fallbackSources",invalid);
            send("POST","/models",admin,model,400);
        }
        f.remove("authoritySource");
        f.put("fallbackSources",List.of("CRM"));
        send("POST","/models",admin,model,400);
        send("POST","/sources",admin,Map.of("code","PIM-RANK","title","产品档案"),200);
        f.put("authoritySource","ERP");
        f.put("fallbackSources",List.of("crm","pim-rank"));
        send("POST","/models",admin,model,200);
        var saved=send("GET","/models/"+d+"/versions/1",reviewer,null,200).path("fields").get(0).path("fallbackSources");
        assertEquals("CRM",saved.get(0).asText());
        assertEquals("PIM-RANK",saved.get(1).asText());
    }

    @Test
    void changingPriorityNeverReplaysOldCandidatesOrMutatesPublishedFeed() throws Exception {
        String d="RANKVERSION";
        var serial=Map.of("code","SERIAL","title","序列号","type","TEXT","unique",true);
        var ranked=new java.util.HashMap<String,Object>(Map.of("code","CAP","title","流量","type","DECIMAL","authoritySource","ERP",
                "fallbackSources",List.of("CRM")));
        send("POST","/models",admin,Map.of("code",d,"title","设备","fields",List.of(serial,ranked)),200);
        var first=stageImport(capacityBatch(d,"CRM","C1","20"));
        assertEquals("CRM",first.path("authorityDecisions").get(0).path("winner").asText());
        publish(first.path("change"));
        var link=new java.util.HashMap<>(capacityBatch(d,"ERP","JOIN",null));
        link.put("linkExisting",true);
        publish(stageImport(link).path("change"));
        var primary=stageImport(capacityBatch(d,"ERP","E1","80"));
        publish(primary.path("change"));
        ranked.put("authoritySource","CRM");
        ranked.put("fallbackSources",List.of("ERP"));
        var next=Map.of("code",d,"title","设备","version",1,"fields",List.of(serial,ranked));
        var token=send("PUT","/models/"+d+"/draft",admin,Map.of("model",next,"reason","更换维护责任"),200).path("token").asText();
        send("POST","/models/"+d+"/publish?token="+token,admin,Map.of(),200);
        var reserve=stageImport(capacityBatch(d,"ERP","E2","75"));
        assertEquals("KEEP_BASELINE",reserve.path("authorityDecisions").get(0).path("action").asText());
        assertEquals("80",reserve.path("change").path("values").path("CAP").asText());
        var stale=stageImport(capacityBatch(d,"CRM","C2","90"));
        submit(stale.path("change"),"核对报值");publish(reserve.path("change"));
        send("POST",path(stale.path("change"),"approve"),reviewer,decision(2),409);
        send("POST",path(stale.path("change"),"cancel"),steward,decision(2),200);
        var release=stageImport(capacityBatch(d,"CRM","C3",""));
        assertEquals("ERP",release.path("authorityDecisions").get(0).path("winner").asText());
        assertEquals("75",release.path("change").path("values").path("CAP").asText());
        publish(release.path("change"));
        var events=send("GET","/integrations/feed?domain="+d,admin,null,200).path("items");
        assertEquals(5,events.size());
        assertEquals("20",events.get(0).path("values").path("CAP").asText());
        assertEquals(1,events.get(0).path("modelVersion").asInt());
        assertEquals(2,events.get(4).path("modelVersion").asInt());
    }

    private static Map<String, Object> linkBatch(String domain, String key, Map<String, Object> row) {
        return Map.of("source", "CRM", "domain", domain, "batchKey", key, "linkExisting", true, "rows", List.of(row));
    }

    @Test
    void importMatchEvidenceIsScopedAndNeverConvertsABatchAutomatically() throws Exception {
        String d="MATCHINTAKE";
        var fields=List.of(Map.of("code","LICENSE","title","登记号","type","TEXT","unique",true),
                Map.of("code","TAG","title","标识","type","DECIMAL","unique",true));
        send("POST","/models",admin,Map.of("code",d,"title","接入核对","fields",fields),200);
        publish(create(d,"A","CREATE",0,Map.of("NAME","甲方","LICENSE","REG-A","TAG","12")));
        publish(create(d,"B","CREATE",0,Map.of("NAME","乙方","LICENSE","REG-B","TAG","34")));
        var input=batch("CRM",d,"ORIGINAL",List.of(
                row("E1","OTHER","旧称","LICENSE","ｒｅｇ－ａ"),
                Map.of("externalCode","E2","businessCode","OTHER2","values",Map.of("NAME","异名","LICENSE","REG-A","TAG","34.00")),
                row("E3","OTHER3","甲方","LICENSE","NEW-CODE")));
        send("POST","/imports/preview",otherSteward,input,403);
        send("POST","/imports/preview",ingest,input,403);
        var preview=send("POST","/imports/preview",steward,input,200);
        assertFalse(preview.path("ready").asBoolean());
        var rows=preview.path("rows");
        var exact=rows.get(0).path("identityHits").get(0);
        assertEquals("A",exact.path("code").asText());
        assertTrue(exact.path("consistent").asBoolean());
        assertEquals("LICENSE",exact.path("fields").get(0).asText());
        var split=rows.get(1).path("identityHits");
        assertEquals(2,split.size());
        for(var hit:split)assertFalse(hit.path("consistent").asBoolean());
        assertEquals(0,rows.get(2).path("identityHits").size());
        assertEquals("A",rows.get(2).path("candidates").get(0).asText());
        send("POST","/imports",steward,input,422);
        assertEquals(0,send("GET","/imports?domain="+d,admin,null,200).path("total").asInt());
        var selected=linkBatch(d,"ONE",row("E1",exact.path("code").asText(),"旧称","LICENSE","REG-A"));
        assertTrue(send("POST","/imports/preview",steward,selected,200).path("ready").asBoolean());
        publish(stageImport(selected).path("change"));
        assertEquals("甲方",send("GET","/masters/"+d+"/A",admin,null,200).path("master").path("name").asText());
        assertEquals(1,send("GET","/masters/"+d+"/A/source-keys",admin,null,200).path("total").asInt());
    }

    @Test
    void companyNameRuleIsConservativeAndDoesNotDiscardLocationsOrBranches() {
        var rule=NameRule.CN_COMPANY;
        for (var suffix:List.of("有限公司","有限责任公司","股份有限公司")) {
            assertEquals(rule.key("海岚精密"),rule.key("海岚精密"+suffix));
        }
        assertNotEquals(rule.key("海岚"),rule.key("海岚有限公司"));
        assertNotEquals(rule.key("海岚精密"),rule.key("海岚精密有限公司上海分公司"));
        assertNotEquals(rule.key("上海海岚精密"),rule.key("苏州海岚精密有限公司"));
        assertNotEquals(NameRule.EXACT.key("海岚精密"),NameRule.EXACT.key("海岚精密有限公司"));
    }

    @Test
    void versionedNameRuleConnectsLegacyRecordsImportsReviewAndMerge() throws Exception {
        String d="ORGALIASES",root="/models/"+d, groups="/duplicate-groups?domain="+d;
        var fields=List.of(Map.of("code","LICENSE","title","证照","type","TEXT","unique",true));
        send("POST","/models",admin,Map.of("code",d,"title","服务机构","fields",fields),200);
        publish(create(d,"A","CREATE",0,Map.of("NAME","海岚精密","LICENSE","A1")));
        publish(create(d,"B","CREATE",0,Map.of("NAME","海岚精密有限公司","LICENSE","B1")));
        // 模拟 V6 的存量档案；默认规则下不应被重新归组。
        jdbc.update("UPDATE mdm_master SET org_name_key=NULL WHERE domain_code=?",d);
        assertEquals(0,send("GET",groups,steward,null,200).path("items").size());
        var rule=Map.of("code",d,"title","服务机构","fields",fields,"version",1,"nameRule","CN_COMPANY");
        String token=send("PUT",root+"/draft",admin,Map.of("reason","按企业主体提示候选","model",rule),200).path("token").asText();
        String feed="/integrations/feed?domain="+d;
        var before=send("GET",feed,admin,null,200);
        assertEquals("CN_COMPANY",send("POST",root+"/publish?token="+token,admin,Map.of(),200).path("nameRule").asText());
        assertEquals(before,send("GET",feed,admin,null,200));
        assertEquals("EXACT",send("GET",root+"/versions/1",admin,null,200).path("nameRule").asText());
        assertEquals("CN_COMPANY",send("GET",root+"/versions/2",admin,null,200).path("nameRule").asText());
        var group=send("GET",groups,steward,null,200).path("items").get(0);
        String members="/duplicate-groups/"+group.path("key").asText()+"?domain="+d+"&anchor=A";
        assertEquals("B",send("GET",members,steward,null,200).path("items").get(0).path("code").asText());
        var detail=send("GET","/masters/"+d+"/A",steward,null,200);
        assertEquals(0,detail.path("sameNameCandidates").size());
        assertEquals("企业名称主体一致",detail.path("matchCandidates").get(0).path("basis").asText());
        var input=batch("ERP",d,"ALIASES",List.of(row("EXT-C","C","海岚精密股份有限公司","LICENSE","C1")));
        assertEquals(2,send("POST","/imports/preview",steward,input,200).path("rows").get(0).path("candidates").size());
        var receipt=send("POST","/imports",steward,input,200);
        String p="/changes/"+receipt.path("changeIds").get(0).asText();
        send("POST",p+"/submit",steward,Map.of("revision",1),400);
        send("POST",p+"/cancel",steward,decision(1),200);
        var link=linkBatch(d,"NOAUTO",row("EXT-L","A","海岚精密有限公司","LICENSE","DIFFERENT"));
        assertFalse(send("POST","/imports/preview",steward,link,200).path("ready").asBoolean());
        var pair=Map.of("a","A","b","B","aRevision",1,"bRevision",1,"reason","登记资料不同");
        send("POST","/match-exclusions?domain="+d,steward,pair,200);
        assertEquals(0,send("GET",groups,steward,null,200).path("items").size());
        var exclusion=send("GET","/match-exclusions?domain="+d,steward,null,200).path("items").get(0);
        send("POST","/match-exclusions/"+exclusion.path("id").asText()+"/reset?domain="+d,steward,Map.of("reason","复核证照"),200);
        var draft=send("POST","/changes",steward,Map.of("domain",d,"code","A","operation","MERGE","baseRevision",1,
                "mergeCode","B","mergeRevision",1,"values",Map.of("NAME","海岚精密有限公司","LICENSE","A1"),"reason","独立核对后保留法定名称"),200);
        publish(draft);
        assertEquals(0,send("GET",groups,admin,null,200).path("items").size());
        assertEquals("海岚精密有限公司",send("GET","/masters/"+d+"/A",steward,null,200).path("master").path("name").asText());
    }

    @Test
    void nonMatchAppliesToOnePairAndRevisionAcrossIngestDirectoryAndApproval() throws Exception {
        String d="PAIRREVIEW", path="/match-exclusions?domain="+d,groups="/duplicate-groups?domain="+d;
        send("POST","/models",admin,Map.of("code",d,"title","机构","fields",List.of(Map.of("code","TAG","title","编号","type","TEXT"))),200);
        var input=batch("CRM",d,"ORIG",List.of(row("EXT1","A","同名机构","TAG","X")));
        var receipt=send("POST","/imports",steward,input,200);
        publish(send("GET","/changes/"+receipt.path("changeIds").get(0).asText(),steward,null,200).path("change"));
        publish(create(d,"B","CREATE",0,Map.of("NAME","同名机构","TAG","Y")));
        String key=send("GET",groups,reviewer,null,200).path("items").get(0).path("key").asText();
        String anchor="/duplicate-groups/"+key+"?domain="+d+"&anchor=A";
        var merge=send("POST","/changes",steward,Map.of("domain",d,"code","A","operation","MERGE","baseRevision",1,
                "mergeCode","B","mergeRevision",1,"reason","初步判断","values",Map.of("NAME","同名机构","TAG","X")),200);
        submit(merge,"待核实");
        var pair=Map.of("a","B","b","A","aRevision",1,"bRevision",1,"reason","证照不同");
        send("POST",path,reviewer,pair,403);
        send("POST",path,otherSteward,pair,403);
        send("POST",path,steward,Map.of("a","A","b","B","aRevision",1,"bRevision",1,"reason"," "),400);
        send("POST",path,steward,pair,200);
        send("POST",path,admin,Map.of("a","A","b","B","aRevision",1,"bRevision",1,"reason","重复"),409);
        assertEquals(0,send("GET",groups,admin,null,200).path("items").size());
        assertEquals(0,send("GET",anchor,steward,null,200).path("items").size());
        assertEquals(0,send("GET","/masters/"+d+"/A",admin,null,200).path("sameNameCandidates").size());
        assertEquals(0,send("POST","/imports/preview",steward,batch("CRM",d,"PREVIEW",List.of(row("EXT1","A","同名机构","TAG","X"))),200)
                .path("rows").get(0).path("candidates").size());
        send("POST",path(merge,"approve"),reviewer,decision(2),409);
        send("POST",path(merge,"reject"),reviewer,decision(2),200);
        var history=send("GET",path,admin,null,200).path("items").get(0);
        assertEquals("ACTIVE",history.path("status").asText());
        assertEquals("steward",history.path("decided_by").asText());
        String reset="/match-exclusions/"+history.path("id").asText()+"/reset?domain="+d;
        send("POST",reset,admin,Map.of("reason","重新核对"),200);
        send("POST",reset,admin,Map.of("reason","重复"),409);
        assertEquals("RESET",send("GET",path,steward,null,200).path("items").get(0).path("status").asText());
        assertEquals(1,send("GET",anchor,steward,null,200).path("items").size());
        send("POST",path,steward,pair,200);
        publish(create(d,"C","CREATE",0,Map.of("NAME","同名机构","TAG","Z")));
        var members=send("GET",anchor,reviewer,null,200).path("items");
        assertEquals(1,members.size());
        assertEquals("C",members.get(0).path("code").asText());
        // 待发布的字段已经变更，不对这些新证据套用旧结论。
        var changed=batch("CRM",d,"CHANGED",List.of(row("EXT1","A","同名机构","TAG","NEW")));
        assertEquals(2,send("POST","/imports/preview",steward,changed,200).path("rows").get(0).path("candidates").size());
        var revised=send("POST","/imports",steward,changed,200);
        publish(send("GET","/changes/"+revised.path("changeIds").get(0).asText(),steward,null,200).path("change"));
        assertEquals(2,send("GET",anchor,admin,null,200).path("items").size());
        assertEquals("STALE",send("GET",path,admin,null,200).path("items").get(0).path("status").asText());
        send("POST",path,steward,pair,409);
        send("GET",path,consumer,null,403);
    }

    @Test
    void dedupWorklistAndFeedTraceBothSidesAndAcceptOnlyVerifiedOldCodes() throws Exception {
        String d="EQUIPMATCH", groups="/duplicate-groups?domain="+d;
        send("POST","/models",admin,Map.of("code",d,"title","设备","fields",List.of()),200);
        var first=batch("ERP",d,"ORIGINAL",List.of(row("EXT-A","A1","Ｐump","NAME","Ｐump")));
        var receipt=send("POST","/imports",steward,first,200);
        publish(send("GET","/changes/"+receipt.path("changeIds").get(0).asText(),steward,null,200).path("change"));
        for (String code:List.of("B1","C1")) {
            publish(create(d,code,"CREATE",0,Map.of("NAME","pump")));
        }
        var list=send("GET",groups,reviewer,null,200).path("items");
        assertEquals(1,list.size());
        assertEquals(3,list.get(0).path("count").asInt());
        String members="/duplicate-groups/"+list.get(0).path("key").asText()+"?domain="+d;
        assertEquals("A1",send("GET",members,steward,null,200).path("items").get(0).path("code").asText());
        assertEquals("C1",send("GET",members+"&after=B1",steward,null,200).path("items").get(0).path("code").asText());
        send("GET",groups,otherSteward,null,403);
        send("GET",members,readonly,null,403);
        send("GET",members,ingest,null,403);
        send("GET",groups+"&after=bad",admin,null,400);
        var merge=send("POST","/changes",steward,Map.of("domain",d,"code","B1","operation","MERGE","baseRevision",1,
                "mergeCode","A1","mergeRevision",1,"reason","核对铭牌","values",Map.of("NAME","pump")),200);
        submit(merge,"核对完成");
        assertEquals(3,send("GET",members,reviewer,null,200).path("items").size());
        send("POST",path(merge,"approve"),reviewer,decision(2),200);
        var events=send("GET","/integrations/feed?domain="+d,admin,null,200).path("items");
        var left=events.get(events.size()-2);
        var right=send("GET","/integrations/feed?domain="+d+"&limit=1&cursor="+left.path("eventId").asLong(),admin,null,200).path("items").get(0);
        assertEquals("MERGE",left.path("operation").asText());
        assertEquals("B1",left.path("mergedInto").asText());
        assertEquals("B1",right.path("code").asText());
        assertEquals(merge.path("id"),left.path("changeId"));
        assertEquals(left.path("changeId"),right.path("changeId"));
        var second=send("POST","/changes",steward,Map.of("domain",d,"code","C1","operation","MERGE","baseRevision",1,
                "mergeCode","B1","mergeRevision",2,"reason","复核设备重复","values",Map.of("NAME","pump")),200);
        publish(second);
        assertEquals(0,send("GET",groups,admin,null,200).path("items").size());
        assertEquals(0,send("GET",members,steward,null,200).path("items").size());
        var wrong=batch("ERP",d,"UNCORROBORATED",List.of(row("EXT-A","B1","pump","NAME","pump")));
        send("POST","/imports",steward,wrong,400);
        var refresh=batch("ERP",d,"OLD-A1",List.of(row("EXT-A","A1","循环泵","NAME","循环泵")));
        var check=send("POST","/imports/preview",steward,refresh,200);
        assertTrue(check.path("ready").asBoolean());
        assertTrue(check.path("rows").get(0).path("issues").get(0).path("message").asText().contains("C1"));
        var updated=send("POST","/imports",steward,refresh,200);
        var change=send("GET","/changes/"+updated.path("changeIds").get(0).asText(),steward,null,200).path("change");
        assertEquals("C1",change.path("code").asText());
        publish(change);
        assertTrue(send("POST","/imports",steward,refresh,200).path("replay").asBoolean());
        assertEquals("循环泵",send("GET","/masters/"+d+"/C1",admin,null,200).path("master").path("name").asText());
    }

    @Test
    void pagesDuplicateGroupsAndLargeGroupsWithoutPairExpansion() throws Exception {
        String d="MATCHPAGES";
        send("POST","/models",admin,Map.of("code",d,"title","候选分页","fields",List.of()),200);
        for (int g=0;g<26;g++) {
            String name="型号"+g;
            for (int n=0;n<(g==0?27:2);n++) {
                jdbc.update("""
                        INSERT INTO mdm_master(id,domain_code,business_code,display_name,normalized_name,lifecycle,revision,payload_json,updated_at)
                        VALUES(?,?,?,?,?,'ACTIVE',1,?,0)
                        """,UUID.randomUUID().toString(),d,"G"+g+"-"+String.format("%02d",n),name,
                        MdmStore.digest(MdmStore.normalized(name)),mapper.writeValueAsString(Map.of("NAME",name)));
            }
        }
        String groups="/duplicate-groups?domain="+d;
        var page=send("GET",groups,admin,null,200);
        assertEquals(25,page.path("items").size());
        var more=send("GET",groups+"&after="+page.path("nextCursor").asText(),admin,null,200);
        assertEquals(1,more.path("items").size());
        String members="/duplicate-groups/"+MdmStore.digest(MdmStore.normalized("型号0"))+"?domain="+d;
        var first=send("GET",members,admin,null,200);
        assertEquals(25,first.path("items").size());
        var rest=send("GET",members+"&after="+first.path("nextCursor").asText(),admin,null,200).path("items");
        assertEquals(2,rest.size());
        assertEquals("G0-25",rest.get(0).path("code").asText());
    }

    private JsonNode splitFixture(String domain) throws Exception {
        var field=Map.of("code","REG","title","登记号","type","TEXT","unique",true,"required",true);
        send("POST","/models",admin,Map.of("code",domain,"title","登记档案","fields",List.of(field)),200);
        for (String code:List.of("A","B")) {
            String source="A".equals(code)?"CRM":"ERP";
            // 两个来源故意采用相同外部编码，不能仅按编码归还。
            var receipt=send("POST","/imports",steward,batch(source,domain,"INIT-"+domain,
                    List.of(row("SHARED",code,"公司"+code,"REG","ID-"+code))),200);
            publish(send("GET","/changes/"+receipt.path("changeIds").get(0).asText(),steward,null,200).path("change"));
        }
        var merge=send("POST","/changes",steward,Map.of("domain",domain,"code","A","operation","MERGE","baseRevision",1,
                "mergeCode","B","mergeRevision",1,"reason","核对主体","values",Map.of("NAME","合并后","REG","ID-B")),200);
        publish(merge);
        return merge;
    }

    @Test
    void unmergeRestoresTwoSnapshotsAndOnlyTransferredKeysAndCorrelatesCompensatingEvents() throws Exception {
        String d="SPLITACCT", url="/masters/"+d+"/B/unmerge";
        var merge=splitFixture(d);
        var regB=Map.of("field","REG","op","EQ","value","id-b");
        assertEquals(2,fieldSearch(d,"","",List.of(regB),admin,200).path("total").asInt());
        assertEquals(1,fieldSearch(d,"MERGED","",List.of(regB),admin,200).path("total").asInt());
        var request=Map.of("originalChange",merge.path("id").asText(),"reason","核对登记证，确认为两个主体");
        var plan=send("GET",url,reviewer,null,200);
        assertEquals("ID-A",plan.path("keptValues").path("REG").asText());
        assertEquals("ID-B",plan.path("restoredValues").path("REG").asText());
        assertEquals(1,plan.path("movedKeys").asInt());
        send("GET",url,otherSteward,null,403);
        send("POST",url,reviewer,request,403);
        send("POST",url,steward,Map.of("originalChange","stale","reason","核对"),409);
        send("POST",url,steward,Map.of("originalChange",merge.path("id").asText(),"reason"," "),400);
        send("POST","/changes",steward,proposal(d,"A","UNMERGE",2,Map.of()),400);
        var draft=send("POST",url,steward,request,200);
        send("POST",url,steward,request,409);
        submit(draft,"核对两份独立的登记证");
        send("POST",path(draft,"approve"),admin,decision(2),200);
        send("POST",path(draft,"approve"),reviewer,decision(2),409);
        send("GET",url,admin,null,409);
        for(String code:List.of("A","B")){
            var byReg=fieldSearch(d,"ACTIVE","",List.of(Map.of("field","REG","op","EQ","value","ID-"+code)),admin,200);
            assertEquals(1,byReg.path("total").asInt());assertEquals(code,byReg.path("items").get(0).path("code").asText());
            var master=send("GET","/masters/"+d+"/"+code,admin,null,200).path("master");
            assertEquals(3,master.path("revision").asInt());
            assertEquals("ACTIVE",master.path("status").asText());
            assertEquals("ID-"+code,master.path("values").path("REG").asText());
            String src="A".equals(code)?"CRM":"ERP";
            var lookup=send("GET","/source-lookup?domain="+d+"&source="+src+"&externalCode=SHARED",admin,null,200);
            assertEquals(code,lookup.get(0).path("code").asText());
        }
        var events=send("GET","/integrations/feed?domain="+d,admin,null,200).path("items");
        assertEquals(6,events.size());
        for(int i=4;i<6;i++){
            assertEquals("UNMERGE",events.get(i).path("operation").asText());
            assertEquals(merge.path("id"),events.get(i).path("reversesChangeId"));
            assertEquals(draft.path("id"),events.get(i).path("changeId"));
        }
        var details=send("GET","/changes/"+draft.path("id").asText(),admin,null,200);
        assertEquals(merge.path("id"),details.path("originalMerge"));
        assertEquals(2,details.path("published").size());
        var proof=send("GET","/masters/"+d+"/A/field-history/3?field=REG",reviewer,null,200);
        assertEquals("RESTORE",proof.path("channel").asText());
        assertEquals(merge.path("id"),proof.path("originalMerge"));
    }

    @Test
    void rechecksOpenWorkAndUniqueOwnershipOnApprovalWithoutPartialRestore() throws Exception {
        String d="SPLITBLOCK",url="/masters/"+d+"/B/unmerge";
        var merge=splitFixture(d);
        var undo=send("POST",url,steward,Map.of("originalChange",merge.path("id").asText(),"reason","主体需独立"),200);
        submit(undo,"核实主体");
        var pending=create(d,"A","UPDATE",2,Map.of("NAME","修改","REG","ID-B"));
        send("POST",path(undo,"approve"),reviewer,decision(2),409);
        send("POST",path(pending,"cancel"),steward,decision(1),200);
        publish(create(d,"C","CREATE",0,Map.of("NAME","第三方","REG","ID-A")));
        send("POST",path(undo,"approve"),reviewer,decision(2),422);
        assertEquals(5,send("GET","/integrations/feed?domain="+d,admin,null,200).path("items").size());
        assertEquals("MERGED",send("GET","/masters/"+d+"/B",admin,null,200).path("master").path("status").asText());
        assertEquals("A",send("GET","/source-lookup?domain="+d+"&source=ERP&externalCode=SHARED",admin,null,200).get(0).path("code").asText());
    }

    @Test
    void restoresOutgoingReferencesAndBlocksAmbiguousInboundOrLegacyMerges() throws Exception {
        String a="SPLIT-MA",b="SPLIT-MB",url="/masters/MATERIAL/"+b+"/unmerge";
        for(String id:List.of("A","B")){
            publish(create("SUPPLIER","SPLIT-S"+id,"CREATE",0,Map.of("NAME","供应方"+id,"REG_NO","SPLIT-S"+id)));
            publish(create("MATERIAL","SPLIT-M"+id,"CREATE",0,Map.of("NAME","零件"+id,"UNIT","件","SUPPLIER","SPLIT-S"+id)));
        }
        var merge=send("POST","/changes",steward,Map.of("domain","MATERIAL","code",a,"operation","MERGE","baseRevision",1,
                "mergeCode",b,"mergeRevision",1,"reason","复核零件","values",Map.of("NAME","零件A","UNIT","件","SUPPLIER","SPLIT-SA")),200);
        publish(merge);
        String usage="/masters/SUPPLIER/SPLIT-SB/usages";
        assertEquals(0,send("GET",usage,admin,null,200).path("total").asInt());
        var ref=Map.of("code","PART","title","关联物料","type","REFERENCE","referenceDomain","MATERIAL");
        send("POST","/models",admin,Map.of("code","SPLITREF","title","引用检查","fields",List.of(ref)),200);
        publish(create("SPLITREF","DOC","CREATE",0,Map.of("NAME","登记凭证","PART",a)));
        send("GET",url,steward,null,409);
        publish(create("SPLITREF","DOC","RETIRE",1,Map.of()));
        var undo=send("POST",url,steward,Map.of("originalChange",merge.path("id").asText(),"reason","属于两个供应商"),200);
        publish(undo);
        assertEquals(b,send("GET",usage,admin,null,200).path("items").get(0).path("code").asText());
        var again=send("POST","/changes",steward,Map.of("domain","MATERIAL","code",a,"operation","MERGE","baseRevision",3,
                "mergeCode",b,"mergeRevision",3,"reason","重新核对","values",Map.of("NAME","零件A","UNIT","件")),200);
        publish(again);
        assertEquals(merge.path("id"),send("GET","/changes/"+undo.path("id").asText(),admin,null,200).path("originalMerge"));
        // 模拟 V7 遗留记录：空凭据和已核实转移数为零是两种不同情况。
        jdbc.update("DELETE FROM mdm_merge_evidence WHERE merge_id=?",again.path("id").asText());
        send("GET",url,steward,null,409);
    }

    @Test
    void sparseFieldHistoryKeepsAnchorAndSeparatesReadAccessFromApprovalEvidence() throws Exception {
        String d="LINEAGE",code="P1",trace="/masters/"+d+"/"+code+"/field-history";
        send("POST","/models",admin,Map.of("code",d,"title","字段溯源","fields",List.of(Map.of("code","TAG","title","标记","type","TEXT"))),200);
        createAccount("trace.reader","READER",d,"");
        String reader=login("trace.reader");
        for(int i=1;i<=52;i++) {
            publish(create(d,code,i==1?"CREATE":"UPDATE",i-1,Map.of("NAME","档案"+i,"TAG","A")));
        }
        var first=send("GET",trace+"?atRevision=52&field=TAG",reader,null,200);
        assertEquals("A",first.path("value").asText());
        assertEquals(50,first.path("checkedVersions").asInt());
        assertEquals(0,first.path("items").size());
        assertEquals(3,first.path("nextBefore").asInt());
        publish(create(d,code,"UPDATE",52,Map.of("NAME","移除标记")));
        var last=send("GET",trace+"?atRevision=52&field=TAG&before=3",reader,null,200);
        assertEquals("A",last.path("value").asText());
        assertEquals(1,last.path("items").size());
        assertEquals("SET",last.path("items").get(0).path("kind").asText());
        assertFalse(last.path("items").get(0).path("changeId").isTextual());
        var cleared=send("GET",trace+"?atRevision=53&field=TAG",reviewer,null,200).path("items").get(0);
        assertEquals("CLEARED",cleared.path("kind").asText());
        assertEquals("A",cleared.path("before").asText());
        assertTrue(cleared.path("changeId").isTextual());
        send("GET",trace+"/53?field=TAG",reader,null,403);
        send("GET",trace+"?atRevision=1&field=TAG",otherSteward,null,403);
        send("GET",trace+"?atRevision=999&field=TAG",reviewer,null,400);
        send("GET",trace+"?atRevision=1&field=OTHER",reviewer,null,400);
        send("GET",trace+"/51?field=TAG",steward,null,404);
    }

    @Test
    void firstLoadPinsLatestPerKeyThenHandsOverExactlyAtItsFence() throws Exception {
        String d="FIRSTLOAD",base="/integrations/feed/",poll=base+"initial/poll?domain="+d,ack=base+"initial/receipt?domain="+d;
        send("POST","/models",admin,Map.of("code",d,"title","接收台账","fields",List.of()),200);
        createAccount("first.recv","CONSUMER",d,"");
        createAccount("empty.recv","CONSUMER",d,"");
        String recv=login("first.recv"),empty=login("empty.recv");
        var blank=send("POST",poll,empty,null,200);
        assertTrue(blank.path("lastPage").asBoolean());assertTrue(blank.path("items").isEmpty());
        assertFalse(blank.path("progress").path("complete").asBoolean());assertTrue(blank.path("receipt").isTextual());
        for(String c:List.of("A","B","C")) {
            publish(create(d,c,"CREATE",0,Map.of("NAME","最早"+c)));
        }
        publish(create(d,"A","UPDATE",1,Map.of("NAME","截点时A")));
        publish(create(d,"C","RETIRE",1,Map.of("NAME","最早C")));
        var zero=send("POST",ack,empty,Map.of("receipt",blank.path("receipt").asText(),"result","APPLIED"),200);
        assertEquals(0,zero.path("cutoff").asLong());assertTrue(zero.path("complete").asBoolean());
        assertEquals(5,send("POST",base+"poll?domain="+d,empty,null,200).path("items").size());
        send("POST",poll,admin,null,403);send("POST",poll,consumer,null,403);
        send("POST",poll+"&limit=0",recv,null,400);
        var first=send("POST",poll+"&limit=1",recv,null,200);
        var item=first.path("items").get(0);assertEquals("A",item.path("code").asText());assertEquals(2,item.path("revision").asInt());
        long fence=first.path("progress").path("cutoff").asLong();assertFalse(first.path("lastPage").asBoolean());
        var good=Map.of("receipt",first.path("receipt").asText(),"result","APPLIED");
        send("POST",base+"poll?domain="+d,recv,null,409);
        send("POST",ack,empty,good,409);
        send("POST",base+"receipt?domain="+d,recv,good,409);
        publish(create(d,"B","UPDATE",1,Map.of("NAME","截点后B")));publish(create(d,"AA","CREATE",0,Map.of("NAME","后新增")));
        send("POST",ack,recv,Map.of("receipt",first.path("receipt").asText(),"result","TARGET_UNAVAILABLE"),200);
        var monitor=send("GET","/feed-monitor?domain="+d,admin,null,200).path("items");
        assertTrue(monitor.toString().contains("TARGET_UNAVAILABLE"));
        assertEquals(first,send("POST",poll+"&limit=200",recv,null,200));
        assertEquals(1,send("POST",ack,recv,good,200).path("applied").asInt());
        var last=send("POST",poll+"&limit=7",recv,null,200);assertTrue(last.path("lastPage").asBoolean());
        assertEquals(2,last.path("items").size());
        assertEquals("最早B",last.path("items").get(0).path("values").path("NAME").asText());
        assertEquals("RETIRED",last.path("items").get(1).path("status").asText());
        assertEquals(1,send("POST",ack,recv,good,200).path("applied").asInt());
        var lastReply=Map.of("receipt",last.path("receipt").asText(),"result","APPLIED");
        var done=send("POST",ack,recv,lastReply,200);assertTrue(done.path("complete").asBoolean());assertEquals(3,done.path("applied").asInt());
        assertEquals(done,send("POST",ack,recv,lastReply,200));
        assertTrue(send("POST",poll,recv,null,200).path("progress").path("complete").asBoolean());
        var next=send("POST",base+"poll?domain="+d,recv,null,200);
        assertEquals(fence,next.path("confirmedCursor").asLong());assertEquals(2,next.path("items").size());
        assertEquals("截点后B",next.path("items").get(0).path("values").path("NAME").asText());
        assertEquals("AA",next.path("items").get(1).path("code").asText());
        createAccount("incremental.only","CONSUMER",d,"");String old=login("incremental.only");
        send("POST",base+"poll?domain="+d,old,null,200);send("POST",poll,old,null,409);
    }

    @Test
    void simultaneousBootstrapAndAckKeepOneRunAndIncludeMergedTombstones() throws Exception {
        String d="FIRSTMERGE",base="/integrations/feed/initial/",poll=base+"poll?domain="+d;
        splitFixture(d);
        createAccount("copy.merge","CONSUMER",d,"");String recv=login("copy.merge");
        var left=client.sendAsync(request("POST",poll,recv,null),HttpResponse.BodyHandlers.ofString());
        var right=client.sendAsync(request("POST",poll,recv,null),HttpResponse.BodyHandlers.ofString());
        CompletableFuture.allOf(left,right).get();
        assertEquals(200,left.get().statusCode());assertEquals(200,right.get().statusCode());
        var page=mapper.readTree(left.get().body());assertEquals(page,mapper.readTree(right.get().body()));
        var items=page.path("items");assertEquals(2,items.size());assertEquals("B",items.get(1).path("code").asText());
        assertEquals("MERGED",items.get(1).path("status").asText());assertEquals("A",items.get(1).path("mergedInto").asText());
        var all=send("GET","/integrations/feed?domain="+d,admin,null,200).path("items");
        for(var item:items) {
            JsonNode expected=null;
            for(var event:all) {
                if(event.path("code").equals(item.path("code"))) { expected=event; }
            }
            assertEquals(expected,item);
        }
        var ack=request("POST",base+"receipt?domain="+d,recv,Map.of("receipt",page.path("receipt").asText(),"result","APPLIED"));
        var a=client.sendAsync(ack,HttpResponse.BodyHandlers.ofString());var b=client.sendAsync(ack,HttpResponse.BodyHandlers.ofString());
        CompletableFuture.allOf(a,b).get();assertEquals(200,a.get().statusCode());assertEquals(200,b.get().statusCode());
        assertEquals(mapper.readTree(a.get().body()),mapper.readTree(b.get().body()));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM mdm_audit WHERE username='copy.merge' AND action_code='FEED_INIT_COMPLETE'",Integer.class));
    }

    @Test
    void qualityBatchPreviewsCanonicalUniqueValuesAndCannotPartlyDraftWhenOneRecordChanges() throws Exception {
        String d="FIXBATCH",root="/quality/"+d+"/runs";
        send("POST","/models",admin,Map.of("code",d,"title","设备","fields",List.of(Map.of("code","N","title","编号","type","DECIMAL","unique",true))),200);
        for(String c:List.of("A","B","C"))publish(create(d,c,"CREATE",0,Map.of("NAME","设备"+c)));
        String p=root+"/"+send("POST",root,steward,Map.of("field","N","modelVersion",1,"requestKey","BATCH-SCAN"),200).path("id").asText();
        send("POST",p+"/step",steward,Map.of("after",""),200);String url=p+"/batches";
        Map<String,Object> body=new java.util.HashMap<>(Map.of("modelVersion",1,"reason","核对登记册","requestKey","REPAIR-GROUP"));
        var a=Map.of("code","A","revision",1,"value","1.0");var b=Map.of("code","B","revision",1,"value","1");
        body.put("rows",List.of(a,b));
        var bad=send("POST",url+"/preview",steward,body,200);
        assertFalse(bad.path("ready").asBoolean());assertTrue(bad.path("rows").get(0).path("issues").toString().contains("唯一值重复"));
        assertTrue(bad.path("rows").get(1).path("issues").toString().contains("唯一值重复"));
        send("POST",url,steward,body,422);
        body.put("rows",List.of(a,Map.of("code","a","revision",1,"value","1")));send("POST",url,steward,body,400);
        body.put("rows",List.of(a,Map.of("code","B","revision",1,"value","2.0")));
        assertTrue(send("POST",url+"/preview",steward,body,200).path("ready").asBoolean());
        publish(create(d,"B","UPDATE",1,Map.of("NAME","修改设备B")));
        assertTrue(send("POST",url,steward,body,422).path("issues").get(0).path("field").asText().equals("B"));
        assertEquals(0,send("GET",url,steward,null,200).path("total").asInt());
        assertEquals(0,send("GET",p+"/gaps/A/repairs",steward,null,200).path("total").asInt());
        var newer=Map.of("code","B","revision",2,"value","2.0");
        body.put("rows",List.of(newer,a));
        send("POST",url+"/preview",reviewer,body,403);send("POST",url,otherSteward,body,403);
        var first=send("POST",url,steward,body,200);
        String batch=first.path("batch").path("id").asText(),ca=first.path("items").get(0).path("change_id").asText();
        body.put("rows",List.of(a,newer));assertEquals(first,send("POST",url,steward,body,200));
        body.put("reason","改了原因");send("POST",url,steward,body,409);
        createAccount("batch.peer","STEWARD",d,"");String peer=login("batch.peer");
        assertEquals(0,send("GET",url,peer,null,200).path("total").asInt());send("GET",url+"/"+batch,peer,null,404);
        send("GET",url+"/"+batch,reviewer,null,403);
        var denied=send("GET",p+"/gaps",peer,null,200).path("items").get(0);
        assertFalse(denied.path("repairable").asBoolean());assertFalse(denied.path("changeId").isTextual());
        var check2=send("POST",root,admin,Map.of("field","N","modelVersion",1,"requestKey","BATCH-SCAN2"),200);
        String p2=root+"/"+check2.path("id").asText();send("POST",p2+"/step",steward,Map.of("after",""),200);
        assertFalse(send("GET",p2+"/gaps",peer,null,200).path("items").get(0).path("repairable").asBoolean());
        var detail=send("GET","/changes/"+ca,steward,null,200);
        assertEquals(batch,detail.path("qualityBatch").asText());assertEquals("1",detail.path("change").path("values").path("N").asText());
        assertFalse(send("GET","/masters/"+d+"/A",steward,null,200).path("master").path("values").has("N"));
        submit(detail.path("change"),"已核对");send("POST","/changes/"+ca+"/approve",steward,decision(2),403);
        send("POST","/changes/"+ca+"/approve",reviewer,decision(2),200);
        assertFalse(send("GET","/changes/"+ca,reviewer,null,200).has("qualityBatch"));
        var cb=first.path("items").get(1).path("change_id").asText();send("POST","/changes/"+cb+"/cancel",steward,decision(1),200);
        var head=send("GET",url+"/"+batch,admin,null,200).path("batch");
        assertEquals(2,head.path("size").asInt());assertEquals(1,head.path("published").asInt());assertEquals(1,head.path("cancelled").asInt());
        var rows=send("GET",p+"/gaps",peer,null,200).path("items");
        assertFalse(rows.get(0).path("repairable").asBoolean());assertTrue(rows.get(1).path("repairable").asBoolean());
        assertEquals("QUALITY",send("GET","/masters/"+d+"/A/field-history/2?field=N",reviewer,null,200).path("channel").asText());
    }

    @Test
    void batchStorageFailureRollsBackEarlierDraftAndAuditInSameTransaction() throws Exception {
        String d="FIXTX",root="/quality/"+d+"/runs";
        send("POST","/models",admin,Map.of("code",d,"title","事务核对","fields",List.of(Map.of("code","TAG","title","标签","type","TEXT"))),200);
        for(String c:List.of("TX-A","TX-FAIL-B"))publish(create(d,c,"CREATE",0,Map.of("NAME",c)));
        String run=send("POST",root,steward,Map.of("field","TAG","modelVersion",1,"requestKey","TX-SCAN"),200).path("id").asText();
        String path=root+"/"+run;send("POST",path+"/step",steward,Map.of("after",""),200);
        var body=Map.of("modelVersion",1,"reason","事务校验","requestKey","TX-BATCH","rows",List.of(
                Map.of("code","TX-A","revision",1,"value","A"),Map.of("code","TX-FAIL-B","revision",1,"value","B")));
        assertTrue(send("POST",path+"/batches/preview",steward,body,200).path("ready").asBoolean());
        // 只在隔离测试库模拟后续行存储故障，强制越过预检，走真正的 JDBC 事务回滚。
        jdbc.execute("ALTER TABLE mdm_quality_fix ADD CONSTRAINT ck_test_second_fix CHECK(business_code <> 'TX-FAIL-B')");
        try {
            assertEquals(500,status("POST",path+"/batches",steward,body));
            assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM mdm_quality_batch WHERE run_id=?",Integer.class,run));
            assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM mdm_quality_fix WHERE run_id=?",Integer.class,run));
            assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM mdm_change WHERE domain_code=? AND operation='UPDATE'",Integer.class,d));
            assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM mdm_audit WHERE object_id=? AND action_code='QUALITY_REPAIR'",Integer.class,run));
        } finally {
            jdbc.execute("ALTER TABLE mdm_quality_fix DROP CONSTRAINT ck_test_second_fix");
        }
        assertEquals(2,send("POST",path+"/batches",steward,body,200).path("batch").path("size").asInt());
    }

    private Map<String,Object> ref(String key,String target) {
        return Map.of("code",key,"type","REFERENCE","title",key,"referenceDomain",target);
    }
    private JsonNode pathHit(JsonNode result,String d,String code) {
        for(var x:result.path("items")) {
            if(d.equals(x.path("record").path("domain").asText())&&code.equals(x.path("record").path("code").asText()))return x;
        }
        return null;
    }

    @Test
    void referenceImpactFollowsPublishedFieldsWithoutCrossingHiddenBridgesAndChoosesShortestPath() throws Exception {
        String root="PTHROOT",bridge="PTHMID",leaf="PTHLEAF";
        send("POST","/models",admin,Map.of("code",root,"title","起点","fields",List.of(ref("PARENT",root))),200);
        send("POST","/models",admin,Map.of("code",bridge,"title","桥接","fields",List.of(ref("ALT",root),ref("ROOT",root))),200);
        send("POST","/models",admin,Map.of("code",leaf,"title","终点","fields",List.of(ref("VIA",bridge),ref("DIRECT",root))),200);
        publish(create(root,"SRC","CREATE",0,Map.of("NAME","起点")));
        publish(create(root,"LOCAL","CREATE",0,Map.of("NAME","同域子项","PARENT","SRC")));
        publish(create(bridge,"MID","CREATE",0,Map.of("NAME","中间设备","ALT","SRC","ROOT","SRC")));
        publish(create(leaf,"DEEP","CREATE",0,Map.of("NAME","终点甲","VIA","MID")));
        publish(create(leaf,"BOTH","CREATE",0,Map.of("NAME","终点乙","DIRECT","SRC","VIA","MID")));
        var model=Map.of("code",root,"title","起点","version",1,"fields",List.of(ref("PARENT",root),ref("BACK",bridge)));
        var draft=send("PUT","/models/"+root+"/draft",admin,Map.of("model",model,"reason","绑定设备"),200);
        send("POST","/models/"+root+"/publish?token="+draft.path("token").asText(),admin,Map.of(),200);
        publish(create(root,"SRC","UPDATE",1,Map.of("NAME","起点","BACK","MID")));
        publish(create(root,"HIDDENPATH","CREATE",0,Map.of("NAME","只经桥可达","BACK","MID")));
        create(leaf,"UNPUBLISHED","CREATE",0,Map.of("NAME","未发布","VIA","MID"));
        String trace="/masters/"+root+"/SRC/relation-paths";
        var one=send("GET",trace+"?depth=1",reviewer,null,200);assertEquals(3,one.path("items").size());
        var two=send("GET",trace+"?depth=3",reviewer,null,200);assertEquals(5,two.path("items").size());
        assertEquals(1,pathHit(two,leaf,"BOTH").path("distance").asInt());
        var deeper=pathHit(two,leaf,"DEEP");assertEquals(2,deeper.path("distance").asInt());
        assertEquals("ALT",deeper.path("path").get(0).path("field").asText());
        assertEquals("VIA",deeper.path("path").get(1).path("field").asText());
        assertEquals("DEEP",deeper.path("path").get(1).path("sourceCode").asText());
        assertFalse(two.path("truncated").asBoolean());assertNull(pathHit(two,root,"SRC"));
        assertNotNull(pathHit(two,root,"HIDDENPATH"));assertNull(pathHit(two,leaf,"UNPUBLISHED"));
        var out=send("GET","/masters/"+leaf+"/DEEP/relation-paths?direction=OUTBOUND&depth=3",admin,null,200);
        assertEquals(2,out.path("items").size());assertEquals(2,pathHit(out,root,"SRC").path("distance").asInt());
        createAccount("trace.scope","READER",root,"");var scoped=login("trace.scope");
        var limited=send("GET",trace+"?depth=3",scoped,null,200);assertEquals(1,limited.path("items").size());
        assertNotNull(pathHit(limited,root,"LOCAL"));assertFalse(limited.toString().contains(bridge));
        assertFalse(limited.toString().contains("HIDDENPATH"));assertFalse(limited.path("truncated").asBoolean());
        assertTrue(send("GET",trace+"?direction=OUTBOUND",scoped,null,200).path("items").isEmpty());
        send("GET",trace,consumer,null,403);send("GET",trace,readonly,null,403);
        send("GET",trace+"?depth=4",admin,null,400);send("GET",trace+"?direction=BOTH",admin,null,400);
        send("GET",trace.replace("/SRC/","/NONE/"),scoped,null,404);
        publish(create(leaf,"DEEP","RETIRE",1,Map.of()));
        assertNull(pathHit(send("GET",trace+"?depth=2",admin,null,200),leaf,"DEEP"));
        send("GET","/masters/"+leaf+"/DEEP/relation-paths",admin,null,409);
        send("POST","/changes",steward,proposal(root,"SRC","RETIRE",2,Map.of()),409);
    }

    @Test
    void broadReferenceImpactSignalsTruncationWithoutTruncatingDirectWhereUsed() throws Exception {
        String d="PTHFAN",path="/masters/"+d+"/ROOT";
        send("POST","/models",admin,Map.of("code",d,"title","扇出测试","fields",List.of(ref("PARENT",d))),200);
        publish(create(d,"ROOT","CREATE",0,Map.of("NAME","根")));
        for(int i=0;i<101;i++) {
            String c="NODE-"+String.format(java.util.Locale.ROOT,"%03d",i);
            publish(create(d,c,"CREATE",0,Map.of("NAME",c,"PARENT","ROOT")));
        }
        var impact=send("GET",path+"/relation-paths?depth=1",admin,null,200);
        assertTrue(impact.path("truncated").asBoolean());assertEquals(100,impact.path("items").size());
        assertEquals("NODE-000",impact.path("items").get(0).path("record").path("code").asText());
        assertEquals("NODE-099",impact.path("items").get(99).path("record").path("code").asText());
        assertEquals(101,send("GET",path+"/usages?page=1",admin,null,200).path("total").asInt());
    }

    @Test
    void personalViewsAreDomainScopedRevalidatedAndNeverCaptureRowsOrApprovalAuthority() throws Exception {
        String d="VIEWASSET",url="/catalog-views/"+d;
        var field=Map.of("code","GRADE","title","等级","type","CHOICE","choices",List.of("A","B"));
        send("POST","/models",admin,Map.of("code",d,"title","设备","fields",List.of(field)),200);
        createAccount("view.reader","READER",d,"");String reader=login("view.reader");
        var filters=List.of(Map.of("field","GRADE","op","EQ","value","B"));
        var criteria=Map.of("q","","status","ACTIVE","filters",filters);
        var body=Map.of("title","等级 Ｂ","modelVersion",1,"criteria",criteria);
        String id=send("POST",url,reader,body,200).path("id").asText();
        send("POST",url,reader,Map.of("title","等级 b","modelVersion",1,"criteria",criteria),409);
        send("POST",url,reader,Map.of("title","无效","modelVersion",1,"criteria",Map.of("q","","status","ANY","filters",filters)),400);
        assertTrue(send("GET",url,reader,null,200).get(0).path("usable").asBoolean());
        assertTrue(send("GET",url,admin,null,200).isEmpty());
        send("POST",url,admin,body,200);
        assertNotEquals(id,send("GET",url,admin,null,200).get(0).path("id").asText());
        send("DELETE",url+"/"+id,admin,null,404);send("GET",url,consumer,null,403);
        send("GET",url,readonly,null,403);send("GET",url,null,null,401);send("POST",url,null,body,401);
        send("DELETE","/catalog-views/CUSTOMER/"+id,reader,null,403);
        assertEquals(0,fieldSearch(d,"ACTIVE","",filters,reader,200).path("total").asInt());
        publish(create(d,"EQ","CREATE",0,Map.of("NAME","设备甲","GRADE","B")));
        assertEquals(1,fieldSearch(d,"ACTIVE","",filters,reader,200).path("total").asInt());
        publish(create(d,"EQ","UPDATE",1,Map.of("NAME","设备甲","GRADE","A")));
        var changed=Map.of("code","GRADE","title","设备分级","type","CHOICE","choices",List.of("A","C"));
        var draft=send("PUT","/models/"+d+"/draft",admin,Map.of("reason","更新等级","model",Map.of("code",d,"title","设备","version",1,"fields",List.of(changed))),200);
        send("POST","/models/"+d+"/publish?token="+draft.path("token").asText(),admin,Map.of(),200);
        assertFalse(send("GET",url,reader,null,200).get(0).path("usable").asBoolean());
        send("POST",url,reader,body,409);fieldSearch(d,"ACTIVE","",filters,reader,400);
        send("DELETE",url+"/"+id,reader,null,200);
        send("DELETE",url+"/"+id,reader,null,404);
        assertTrue(send("GET",url,reader,null,200).isEmpty());
        assertEquals(1,send("GET","/masters?domain="+d,reader,null,200).path("total").asInt());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM mdm_audit WHERE object_id=? AND detail<>?",Integer.class,id,d));
    }

    @Test
    void concurrentSavedViewNamesDoNotOverwriteAndLimitsArePerOwnerAndDomain() throws Exception {
        String root="/catalog-views/SUPPLIER";
        var c=Map.of("q","我的采购核对","status","","filters",List.of(Map.of("field","COUNTRY","op","PRESENT")));
        var payload=Map.of("title","同名","modelVersion",1,"criteria",c);
        var first=client.sendAsync(request("POST",root,reviewer,payload),HttpResponse.BodyHandlers.ofString());
        var second=client.sendAsync(request("POST",root,reviewer,payload),HttpResponse.BodyHandlers.ofString());
        var statuses=new java.util.ArrayList<>(List.of(first.get().statusCode(),second.get().statusCode()));
        java.util.Collections.sort(statuses);assertEquals(List.of(200,409),statuses);
        for(int n=1;n<12;n++)send("POST",root,reviewer,Map.of("title","收藏"+n,"modelVersion",1,"criteria",c),200);
        send("POST",root,reviewer,Map.of("title","超过上限","modelVersion",1,"criteria",c),400);
        var mine=send("GET",root,reviewer,null,200);assertEquals(12,mine.size());
        send("POST",root,steward,payload,200);
        send("DELETE",root+"/"+mine.get(0).path("id").asText(),reviewer,null,200);
        send("POST",root,reviewer,Map.of("title","新条件","modelVersion",1,"criteria",c),200);
    }

    private JsonNode fieldSearch(String domain,String status,String q,List<?> conditions,String token,int expected) throws Exception {
        return send("POST","/masters/search",token,Map.of("domain",domain,"status",status,"q",q,"filters",conditions),expected);
    }

    @Test
    void browsesBeyondOneHundredPublishedVersionsWithStableAnchorAndScopedApprovalLinks() throws Exception {
        String code="SLICE-01",root="/masters/MATERIAL/"+code,versions=root+"/versions";
        for(int i=1;i<=102;i++) {
            publish(create("MATERIAL",code,i==1?"CREATE":"UPDATE",i-1,Map.of("NAME","轴承"+i,"UNIT","件")));
        }
        var first=send("GET",versions,readonly,null,200);
        assertEquals(102,first.path("anchor").asInt());assertEquals(25,first.path("items").size());
        assertFalse(first.path("items").get(0).has("values"));assertFalse(first.path("items").get(0).has("changeId"));
        publish(create("MATERIAL",code,"UPDATE",102,Map.of("NAME","轴承103","UNIT","套")));
        var list=first;int seen=0;
        while(true){
            for(var item:list.path("items")) {assertEquals(102-seen,item.path("revision").asInt());seen++;}
            if(!list.path("nextBefore").isNumber())break;
            list=send("GET",versions+"?at=102&before="+list.path("nextBefore").asInt(),readonly,null,200);
        }
        assertEquals(102,seen);assertEquals(2,list.path("items").size());
        assertEquals(103,send("GET",versions,readonly,null,200).path("anchor").asInt());
        assertEquals(100,send("GET",root,readonly,null,200).path("versions").size());
        assertTrue(send("GET",root+"?versionPreview=false",readonly,null,200).path("versions").isEmpty());
        var original=send("GET",versions+"/1",readonly,null,200);
        assertEquals("轴承1",original.path("snapshot").path("values").path("NAME").asText());
        assertEquals(1,original.path("model").path("version").asInt());
        for(String limited:List.of(readonly,otherSteward)) {
            assertFalse(send("GET",versions+"/1",limited,null,200).path("snapshot").has("changeId"));
            assertFalse(send("GET",versions+"/compare?from=1&to=103",limited,null,200).path("before").has("changeId"));
            assertFalse(send("GET",root,limited,null,200).path("versions").get(0).has("changeId"));
        }
        for(String allowed:List.of(admin,reviewer,steward)) {
            String id=send("GET",versions+"/1",allowed,null,200).path("snapshot").path("changeId").asText();
            assertEquals(code,send("GET","/changes/"+id,allowed,null,200).path("change").path("code").asText());
        }
        for(String bad:List.of("?at=104","?at=2&before=3","?before=10","?at=1&before=0"))send("GET",versions+bad,admin,null,400);
        send("GET",versions+"/104",admin,null,404);send("GET",versions+"/0",admin,null,400);
        send("GET",versions,consumer,null,403);send("GET",versions+"/1",consumer,null,403);
        send("GET","/masters/CUSTOMER/"+code+"/versions/1",readonly,null,403);
    }

    @Test
    void publishedTypedFieldsCombineWithCatalogWithoutReadingDrafts() throws Exception {
        String d="FINDPROP";
        send("POST","/models",admin,Map.of("code",d,"title","受控资产","fields",List.of(
                Map.of("code","CAP","title","容量","type","DECIMAL"),Map.of("code","DUE","title","有效日","type","DATE"),
                Map.of("code","TAG","title","标记","type","TEXT"),Map.of("code","GRADE","title","等级","type","CHOICE","choices",List.of("A","B")),
                ref("PARENT",d))),200);
        publish(create(d,"A","CREATE",0,Map.of("NAME","根资产","CAP","0","TAG","Ａ  %","DUE","2024-02-29","GRADE","A")));
        publish(create(d,"B","CREATE",0,Map.of("NAME","普通资产","CAP","2","PARENT","A")));
        publish(create(d,"C","CREATE",0,Map.of("NAME","采购资产","CAP","10.000000","TAG","A 10","DUE","2024-03-01")));
        publish(create(d,"D","CREATE",0,Map.of("NAME","未知资产")));
        publish(create(d,"E","CREATE",0,Map.of("NAME","大型资产","CAP","999999999999999999.999999")));
        var range=Map.of("field","CAP","op","BETWEEN","value","2","upper","10");
        var noDate=Map.of("field","DUE","op","EMPTY");
        assertEquals(2,fieldSearch(d,"ACTIVE","资产",List.of(range),admin,200).path("total").asInt());
        assertEquals("B",fieldSearch(d,"ACTIVE","资产",List.of(range,noDate),admin,200).path("items").get(0).path("code").asText());
        assertEquals(1,fieldSearch(d,"","",List.of(Map.of("field","CAP","op","EMPTY")),admin,200).path("total").asInt());
        assertEquals(4,fieldSearch(d,"","",List.of(Map.of("field","CAP","op","PRESENT")),admin,200).path("total").asInt());
        assertEquals(1,fieldSearch(d,"","",List.of(Map.of("field","CAP","op","GTE","value","999999999999999999.999998")),admin,200).path("total").asInt());
        assertEquals(1,fieldSearch(d,"","",List.of(Map.of("field","TAG","op","EQ","value","a %"),
                Map.of("field","DUE","op","LTE","value","2024-02-29"),Map.of("field","GRADE","op","EQ","value","A")),admin,200).path("total").asInt());
        assertEquals(1,fieldSearch(d,"","",List.of(Map.of("field","PARENT","op","EQ","value","a")),admin,200).path("total").asInt());
        var eq=Map.of("field","CAP","op","EQ","value","02.000000");
        var draft=create(d,"B","UPDATE",1,Map.of("NAME","普通资产","CAP","-3"));
        submit(draft,"记录旧值可查");
        assertEquals(1,fieldSearch(d,"","",List.of(eq),steward,200).path("total").asInt());
        send("POST",path(draft,"approve"),reviewer,decision(2),200);
        assertEquals(0,fieldSearch(d,"","",List.of(eq),steward,200).path("total").asInt());
        assertEquals(0,fieldSearch(d,"","",List.of(Map.of("field","PARENT","op","PRESENT")),admin,200).path("total").asInt());
        publish(create(d,"B","RETIRE",2,Map.of()));
        var minus=Map.of("field","CAP","op","EQ","value","-3");
        assertEquals(0,fieldSearch(d,"ACTIVE","",List.of(minus),admin,200).path("total").asInt());
        assertEquals(1,fieldSearch(d,"RETIRED","",List.of(minus),admin,200).path("total").asInt());
        fieldSearch(d,"","",List.of(range),consumer,403);fieldSearch(d,"","",List.of(range),readonly,403);
        for(var invalid:List.of(Map.of("field","DUE","op","EQ","value","2024-02-30"),Map.of("field","NAME","op","EMPTY"),
                Map.of("field","CAP","op","BETWEEN","value","10","upper","2"),Map.of("field","TAG","op","GTE","value","a"),
                Map.of("field","GRADE","op","EQ","value","a"),Map.of("field","CAP","op","PREFIX","value","2"),
                Map.of("field","DUE","op","PRESENT","value","wrong"))) {
            fieldSearch(d,"","",List.of(invalid),admin,400);
        }
        fieldSearch(d,"","",List.of(eq,range),admin,400);
    }

    private JsonNode create(String domain, String code, String operation, int revision, Map<String,String> values) throws Exception {
        return send("POST","/changes",steward,proposal(domain,code,operation,revision,values),200);
    }

    private void publish(JsonNode draft) throws Exception {
        submit(draft,"核对通过");
        send("POST",path(draft,"approve"),reviewer,decision(2),200);
    }

    private void submit(JsonNode draft, String note) throws Exception {
        send("POST",path(draft,"submit"),steward,Map.of("revision",1,"note",note),200);
    }

    private static Map<String,Object> decision(int revision) {
        return Map.of("revision",revision,"note","复核通过");
    }

    private static String path(JsonNode draft, String action) {
        return "/changes/"+draft.path("id").asText()+"/"+action;
    }

    private static Map<String,Object> proposal(String domain,String code,String op,int rev,Map<String,String> values) {
        return Map.of("domain",domain,"code",code,"operation",op,"baseRevision",rev,"values",values,"reason","测试申请");
    }

    private static Map<String,Object> batch(String source,String domain,String key,List<Map<String,Object>> rows) {
        return Map.of("source",source,"domain",domain,"batchKey",key,"rows",rows);
    }

    @Test
    void draftJournalSeparatesAttemptsSnapshotsAndPublishedChainWithoutExposingTokens() throws Exception {
        String d="DRAFTTRAIL",r="/models/"+d,h=r+"/draft-history";
        send("POST","/models",admin,Map.of("code",d,"title","原始域名","fields",List.of()),200);
        var m=Map.of("code",d,"version",1,"title","撤回候选","fields",List.of());
        var abandoned=send("PUT",r+"/draft",admin,Map.of("model",m,"reason","首次尝试"),200);
        send("POST",r+"/discard?token="+abandoned.path("token").asText(),admin,Map.of(),200);
        var body=new java.util.HashMap<String,Object>();
        m=Map.of("code",d,"version",1,"title","新版域名","fields",List.of());
        body.put("model",m);body.put("reason","更名依据");
        var first=send("PUT",r+"/draft",admin,body,200);
        body.put("token",first.path("token").asText());
        assertEquals(first,send("PUT",r+"/draft",admin,body,200));
        assertEquals(2,send("GET",h,admin,null,200).path("total").asInt());
        body.put("reason","业务复核说明");
        var second=send("PUT",r+"/draft",admin,body,200);
        send("PUT",r+"/draft",admin,body,409);
        var added=Map.of("code","ZONE","type","TEXT","title","区属");
        body.put("model",Map.of("code",d,"version",1,"title","新版域名","fields",List.of(added)));
        body.put("token",second.path("token").asText());
        var third=send("PUT",r+"/draft",admin,body,200);
        var pending=create(d,"PENDING","CREATE",0,Map.of("NAME","待提交"));
        String publish=r+"/publish?token="+third.path("token").asText();
        send("POST",publish,admin,Map.of(),409);
        assertEquals("OPEN",send("GET",h,admin,null,200).path("items").get(0).path("outcome").asText());
        send("POST",path(pending,"cancel"),steward,decision(1),200);
        send("POST",publish,admin,Map.of(),200);
        var chain=send("GET",h+"?publishedVersion=2",admin,null,200);
        assertEquals(3,chain.path("total").asInt());
        var rows=chain.path("items");
        assertEquals("PUBLISHED",rows.get(0).path("outcome").asText());
        assertEquals("REPLACED",rows.get(1).path("outcome").asText());
        assertEquals(rows.get(1).path("number"),rows.get(0).path("previous"));
        assertEquals(2,rows.get(0).path("publishedVersion").asInt());
        assertEquals("admin",rows.get(0).path("closedBy").asText());
        String selected=h+"/"+rows.get(0).path("number").asLong();
        var detail=send("GET",selected,admin,null,200);
        assertTrue(detail.path("differences").toString().contains("ZONE"));
        assertFalse(detail.path("differences").toString().contains("DOMAIN_TITLE"));
        assertFalse(detail.toString().contains(third.path("token").asText()));
        var noteOnly=send("GET",h+"/"+rows.get(1).path("number").asLong(),admin,null,200);
        assertEquals(0,noteOnly.path("differences").size());
        assertEquals("更名依据",noteOnly.path("previous").path("reason").asText());
        assertEquals("业务复核说明",noteOnly.path("selected").path("reason").asText());
        var all=send("GET",h,admin,null,200).path("items");
        assertEquals(4,all.size());
        assertEquals("DISCARDED",all.get(3).path("outcome").asText());
        assertTrue(rows.get(2).path("previous").isNull());
        send("GET",selected,reviewer,null,403);send("GET",h,steward,null,403);
        send("GET","/models/ORG/draft-history/"+rows.get(0).path("number").asLong(),admin,null,404);
        send("POST",r+"/publish?token="+first.path("token").asText(),admin,Map.of(),409);
        send("GET",h+"?publishedVersion=99",admin,null,404);
    }

    @Test
    void comparesFrozenModelVersionsDraftAndPublishedRecordsWithoutLookingAtLatestSchema() throws Exception {
        String d="MODELDIFF",root="/models/"+d;
        var grade=Map.of("code","GRADE","type","CHOICE","title","等级","choices",List.of("A","B"));
        var price=Map.of("code","AMT","type","DECIMAL","title","金额","authoritySource","ERP","fallbackSources",List.of("CRM"));
        send("POST","/models",admin,Map.of("code",d,"title","资产资料","fields",List.of(grade,price)),200);
        publish(create(d,"A01","CREATE",0,Map.of("NAME","测试资产","GRADE","A","AMT","1")));
        var updated=new java.util.HashMap<String,Object>(grade);
        updated.put("choices",List.of("B","A","C"));updated.put("required",true);updated.put("title","信用等级");
        var nextPrice=new java.util.HashMap<String,Object>(price);
        nextPrice.put("authoritySource","CRM");nextPrice.put("fallbackSources",List.of("ERP"));
        nextPrice.put("maximum","999999999999999999.999999");
        var link=Map.of("code","PARENT","type","REFERENCE","title","上级","referenceDomain",d);
        var model2=Map.of("code",d,"version",1,"title","信用档案","nameRule","CN_COMPANY","fields",List.of(link,updated,nextPrice));
        var saved=send("PUT",root+"/draft",admin,Map.of("model",model2,"reason","加入层级并调整信用标准"),200);
        String token="?token="+saved.path("token").asText(),draftPath=root+"/draft/compare"+token;
        var diff=send("GET",draftPath,admin,null,200);
        var items=diff.path("differences");
        assertTrue(diff.path("to").path("version").isNull());
        assertEquals("创建数据域",diff.path("from").path("reason").asText());
        var indexed=new java.util.HashMap<String,JsonNode>();
        items.forEach(item->indexed.put(item.path("field").asText()+"/"+item.path("property").asText(),item));
        assertEquals("999999999999999999.999999",indexed.get("AMT/MAXIMUM").path("after").get(0).asText());
        assertEquals("CRM",indexed.get("AMT/SOURCE_ORDER").path("after").get(0).asText());
        assertEquals("ERP",indexed.get("AMT/SOURCE_ORDER").path("before").get(0).asText());
        assertEquals("信用等级",indexed.get("GRADE/TITLE").path("after").get(0).asText());
        assertEquals(3,indexed.get("GRADE/CHOICES").path("after").size());
        assertEquals(d,indexed.get("PARENT/REFERENCE").path("after").get(0).asText());
        assertFalse(items.toString().contains("FIELD_ORDER"));
        send("GET",draftPath,reviewer,null,403);send("GET",root+"/draft/compare?token=stale",admin,null,409);
        send("POST",root+"/publish"+token,admin,Map.of(),200);
        send("GET",draftPath,admin,null,409);
        String pair=root+"/versions/compare?from=1&to=2";
        var published=send("GET",pair,steward,null,200);
        var scopeModels=send("GET","/models",otherSteward,null,200);
        assertEquals(1,scopeModels.size());assertEquals("MATERIAL",scopeModels.get(0).path("code").asText());
        assertEquals(items,published.path("differences"));
        assertEquals("admin",published.path("to").path("publisher").asText());
        assertTrue(published.path("to").path("publishedAt").asLong()>0);
        send("GET",pair,otherSteward,null,403);send("GET",pair,ingest,null,403);
        send("GET",root+"/versions/compare?from=1&to=1",admin,null,400);
        send("GET",root+"/versions/compare?from=1&to=3",admin,null,404);
        publish(create(d,"A01","UPDATE",1,Map.of("NAME","核对资产","GRADE","A","AMT","1")));
        var record=send("GET","/masters/"+d+"/A01/versions/compare?from=1&to=2",reviewer,null,200);
        assertEquals(1,record.path("beforeModel").path("version").asInt());
        assertEquals(2,record.path("afterModel").path("version").asInt());
        var next=new java.util.HashMap<String,Object>(model2);
        next.put("version",2);next.put("fields",List.of(nextPrice,link,updated));
        var s3=send("PUT",root+"/draft",admin,Map.of("model",next,"reason","调整表单顺序"),200);
        send("POST",root+"/publish?token="+s3.path("token").asText(),admin,Map.of(),200);
        assertEquals(published,send("GET",pair,reviewer,null,200));
        var order=send("GET",root+"/versions/compare?from=2&to=3",admin,null,200).path("differences");
        assertEquals(1,order.size());assertEquals("FIELD_ORDER",order.get(0).path("property").asText());
        assertTrue(send("GET",root+"/versions/compare?from=1&to=3",admin,null,200).path("differences").size()>1);
    }

    @Test
    void sourceChoiceTranslationPinsPreviewAndApprovalEvidenceToOriginalInputs() throws Exception {
        String d="TRANSCODE",root="/choice-mappings/"+d;
        var field=Map.of("code","GRADE","title","等级","type","CHOICE","unique",true,"choices",List.of("金","银"));
        send("POST","/models",admin,Map.of("code",d,"title","来源字典测试","fields",List.of(field)),200);
        var first=choiceRule("GD","金",true,0);
        send("PUT",root+"/ERP",steward,first,403);
        send("GET",root+"/ERP",otherSteward,null,403);
        send("PUT",root+"/ERP",admin,choiceRule("GD","错误值",true,0),400);
        assertEquals(1,send("PUT",root+"/ERP",admin,first,200).path("version").asInt());
        send("PUT",root+"/ERP",admin,first,409);
        send("PUT",root+"/CRM",admin,choiceRule("GD","银",true,0),200);
        var batch=new java.util.HashMap<String,Object>(batch("ERP",d,"SOURCE-1",List.of(row("ERP001","C-1","钢材等级","GRADE","gd"))));
        var preview=send("POST","/imports/preview",steward,batch,200);
        assertTrue(preview.path("ready").asBoolean());
        assertTrue(preview.path("rows").get(0).path("issues").toString().contains("gd → 金"));
        batch.put("mappingVersion",1);
        send("PUT",root+"/ERP",admin,choiceRule("AG","银",true,1),200);
        send("POST","/imports",steward,batch,409);
        batch.put("mappingVersion",2);
        var received=send("POST","/imports",steward,batch,200);
        String id=received.path("changeIds").get(0).asText();
        var detail=send("GET","/changes/"+id,steward,null,200);
        assertEquals("金",detail.path("change").path("values").path("GRADE").asText());
        assertEquals("gd",detail.path("choiceEvidence").get(0).path("raw").asText());
        assertEquals(1,detail.path("choiceEvidence").get(0).path("ruleVersion").asInt());
        assertTrue(send("GET","/imports/"+received.path("id").asText(),steward,null,200).get(0).path("input_json").asText().contains("gd"));
        send("PUT",root+"/ERP",admin,choiceRule("GD","银",true,2),200);
        publish(detail.path("change"));
        assertTrue(send("POST","/imports",steward,batch,200).path("replay").asBoolean());
        assertEquals("金",send("GET","/masters/"+d+"/C-1",steward,null,200).path("master").path("values").path("GRADE").asText());
        // 仅关联来源也要用入库时绑定的版本，不可以审批时按新字典重新翻译。
        send("PUT",root+"/CRM",admin,choiceRule("Z1","金",true,1),200);
        var record=row("CRM002","C-1","钢材等级","GRADE","Z1");
        var link=new java.util.HashMap<String,Object>(batch("CRM",d,"LINK",List.of(record)));
        var candidate=send("POST","/imports/preview",steward,link,200).path("rows").get(0);
        assertEquals("金",candidate.path("translations").get(0).path("standard").asText());
        assertEquals("C-1",candidate.path("identityHits").get(0).path("code").asText());
        link.put("linkExisting",true);
        var linkResult=send("POST","/imports",steward,link,200);
        String linkId=linkResult.path("changeIds").get(0).asText();
        send("PUT",root+"/CRM",admin,choiceRule("Z1","银",true,2),200);
        var linked=send("GET","/changes/"+linkId,steward,null,200);
        assertEquals("金",linked.path("sourceEvidence").path("GRADE").asText());
        publish(linked.path("change"));
        var trace="/masters/"+d+"/C-1/field-history";
        var history=send("GET",trace+"?field=GRADE&atRevision=2",reviewer,null,200);
        assertEquals(1,history.path("items").size());
        assertEquals(1,history.path("items").get(0).path("revision").asInt());
        var origin=send("GET",trace+"/1?field=GRADE",reviewer,null,200);
        assertEquals("gd",origin.path("raw").asText());
        assertEquals("金",origin.path("translated").asText());
        assertEquals(1,origin.path("ruleVersion").asInt());
        send("GET",trace+"/2?field=GRADE",reviewer,null,404);
        assertEquals(3,send("GET",root+"/CRM/history",reviewer,null,200).path("total").asInt());
        var unknown=batch("CRM",d,"UNKNOWN",List.of(row("A000","C-3","未登记","GRADE","NO-MATCH")));
        assertFalse(send("POST","/imports/preview",steward,unknown,200).path("ready").asBoolean());
    }

    private static Map<String,Object> choiceRule(String external,String target,boolean enabled,int version) {
        return Map.of("field","GRADE","external",external,"canonical",target,"enabled",enabled,"modelVersion",1,
                "version",version,"reason","数据标准复核");
    }

    @Test
    void evolvingModelRejectsActiveRulesWithMissingTargetOrShadowedCanonical() throws Exception {
        String d="LOOKUPMODEL",root="/models/"+d,p="/choice-mappings/"+d+"/ERP";
        var original=Map.of("code","GRADE","type","CHOICE","title","品级","choices",List.of("STD","SR"));
        send("POST","/models",admin,Map.of("code",d,"title","字典兼容性","fields",List.of(original)),200);
        send("PUT",p,admin,choiceRule("std","SR",true,0),400);
        send("PUT",p,admin,choiceRule("EXT","SR",true,0),200);
        var next=Map.of("code","GRADE","type","CHOICE","title","品级","choices",List.of("STD","EXT"));
        var draft=send("PUT",root+"/draft",admin,Map.of("model",Map.of("code",d,"version",1,"title","字典兼容性","fields",List.of(next)),
                "reason","切换标准值"),200);
        String token="?token="+draft.path("token").asText();
        assertTrue(send("GET",root+"/impact"+token,admin,null,200).path("mappingBlockers").get(0).asText().contains("ERP"));
        send("POST",root+"/publish"+token,admin,Map.of(),409);
        send("PUT",p,admin,choiceRule("EXT","",false,1),200);
        assertEquals(0,send("GET",root+"/impact"+token,admin,null,200).path("mappingBlockers").size());
        send("POST",root+"/publish"+token,admin,Map.of(),200);
    }

    @Test
    void remediationCreatesOneGovernedDraftWithoutDisclosingUnsubmittedDetails() throws Exception {
        String d="REMEDY",root="/quality/"+d+"/runs";
        send("POST","/models",admin,Map.of("code",d,"title","设备补录","fields",List.of(
                Map.of("code","ZONE","title","区域","type","CHOICE","choices",List.of("东","西")))),200);
        publish(create(d,"E01","CREATE",0,Map.of("NAME","输送设备")));
        var run=send("POST",root,steward,Map.of("field","ZONE","modelVersion",1,"requestKey","FIX-SCAN"),200);
        String p=root+"/"+run.path("id").asText(),fix=p+"/gaps/E01/repair";
        send("POST",p+"/step",steward,Map.of("after",""),200);
        var body=Map.of("value","东","reason","经资产管理员核实","revision",1,"modelVersion",1,"requestKey","FIX-ONE");
        send("POST",fix,reviewer,body,403);
        send("POST",fix,otherSteward,body,403);
        send("POST",p+"/gaps/NONE/repair",steward,body,404);
        send("POST",fix,steward,Map.of("value","北","reason","校验","revision",1,"modelVersion",1,"requestKey","INVALID"),422);
        var draft=send("POST",fix,steward,body,200);
        String detail="/changes/"+draft.path("id").asText();
        assertEquals(draft,send("POST",fix,steward,body,200));
        send("POST",fix,steward,Map.of("value","西","reason","校验","revision",1,"modelVersion",1,"requestKey","FIX-ONE"),409);
        assertEquals(run.path("id"),send("GET",detail,steward,null,200).path("qualityOrigin").path("run"));
        var hidden=send("GET",p+"/gaps",reviewer,null,200).path("items").get(0);
        assertEquals("RESTRICTED",hidden.path("changeState").asText());
        assertFalse(hidden.path("changeId").isTextual());assertFalse(hidden.path("handler").isTextual());
        assertEquals("MISSING",hidden.path("currentStatus").asText());
        send("PUT",detail+"?revision=1",steward,proposal(d,"E01","UPDATE",1,Map.of("NAME","更名","ZONE","东")),400);
        send("PUT",detail+"?revision=1",steward,proposal(d,"E01","UPDATE",1,Map.of("NAME","输送设备")),400);
        var second=send("POST",root,admin,Map.of("field","ZONE","modelVersion",1,"requestKey","FIX-SCAN2"),200);
        String p2=root+"/"+second.path("id").asText();
        send("POST",p2+"/step",admin,Map.of("after",""),200);
        send("POST",p2+"/gaps/E01/repair",admin,body,409);
        submit(draft,"核对");
        assertEquals(draft.path("id"),send("GET",p+"/gaps",reviewer,null,200).path("items").get(0).path("changeId"));
        send("POST",path(draft,"reject"),reviewer,decision(2),200);
        send("POST",path(draft,"cancel"),steward,decision(3),200);
        var next=new java.util.HashMap<String,Object>(body);
        next.put("requestKey","FIX-TWO");
        var retry=send("POST",fix,steward,next,200);
        publish(retry);
        var source=send("GET","/masters/"+d+"/E01/field-history/2?field=ZONE",reviewer,null,200);
        assertEquals("QUALITY",source.path("channel").asText());
        assertEquals(run.path("id"),source.path("qualityRun"));
        var gap=send("GET",p+"/gaps",reviewer,null,200).path("items").get(0);
        assertEquals(2,gap.path("attempts").asInt());
        assertEquals("PUBLISHED",gap.path("changeState").asText());assertEquals("FILLED",gap.path("currentStatus").asText());
        assertEquals(1,gap.path("revision").asInt());assertEquals(2,gap.path("currentRevision").asInt());
        var attempts=send("GET",p+"/gaps/E01/repairs",reviewer,null,200).path("items");
        assertEquals(retry.path("id"),attempts.get(0).path("changeId"));
        assertEquals("RESTRICTED",attempts.get(1).path("state").asText());assertFalse(attempts.get(1).path("changeId").isTextual());
        assertEquals(draft.path("id"),send("GET",p+"/gaps/E01/repairs",steward,null,200).path("items").get(1).path("changeId"));
        send("POST",p2+"/gaps/E01/repair",admin,body,409);
    }

    @Test
    void qualitySnapshotKeepsHistoryButReportsCurrentRemediation() throws Exception {
        String d="QUALITYOPS",root="/quality/"+d+"/runs";
        var field=Map.of("code","SERIAL","title","设备序列号","type","TEXT");
        send("POST","/models",admin,Map.of("code",d,"title","质量评估","fields",List.of(field)),200);
        // 101 个独立业务编码，跨过首段；正式写入用同一发布事务而非伪造历史事件。
        for(int i=0;i<101;i++) {
            String c="Q%03d".formatted(i);
            var values=i==0||i==100?Map.of("NAME",c):Map.of("NAME",c,"SERIAL","S"+i);
            publish(create(d,c,"CREATE",0,values));
        }
        String inputKey="CHECK-VER1";
        var body=Map.of("field","SERIAL","modelVersion",1,"requestKey",inputKey);
        var run=send("POST",root,steward,body,200);
        String path=root+"/"+run.path("id").asText();
        assertEquals(run,send("POST",root,steward,body,200));
        send("POST",root,admin,Map.of("field","SERIAL","modelVersion",1,"requestKey","SECOND"),409);
        send("POST",root,reviewer,body,403);
        send("GET",path,otherSteward,null,403);
        send("GET",root,ingest,null,403);
        send("GET",path+"/gaps",readonly,null,403);
        send("POST",path+"/step",reviewer,Map.of("after",""),403);
        var initial=Map.of("after","");
        var req1=client.sendAsync(request("POST",path+"/step",steward,initial),HttpResponse.BodyHandlers.ofString());
        var req2=client.sendAsync(request("POST",path+"/step",admin,initial),HttpResponse.BodyHandlers.ofString());
        var one=req1.get();
        var two=req2.get();
        assertEquals(200,one.statusCode());assertEquals(200,two.statusCode());
        assertEquals(mapper.readTree(one.body()),mapper.readTree(two.body()));
        var partial=mapper.readTree(one.body());
        assertEquals("RUNNING",partial.path("state").asText());
        assertEquals(100,partial.path("examined").asInt());
        assertEquals(1,partial.path("missing").asInt());
        publish(create(d,"Q100","UPDATE",1,Map.of("NAME","设备一百","SERIAL","已补登记")));
        publish(create(d,"Q000","RETIRE",1,Map.of("NAME","Q000")));
        publish(create(d,"Q101","CREATE",0,Map.of("NAME","截止后新增")));
        var done=send("POST",path+"/step",steward,Map.of("after",partial.path("after").asText()),200);
        assertEquals("FINISHED",done.path("state").asText());
        assertEquals(101,done.path("examined").asInt());
        assertEquals(2,done.path("missing").asInt());
        var gaps=send("GET",path+"/gaps",reviewer,null,200).path("items");
        assertEquals("RETIRED",gaps.get(0).path("currentStatus").asText());
        assertEquals("FILLED",gaps.get(1).path("currentStatus").asText());
        assertEquals(1,gaps.get(1).path("revision").asInt());
        assertEquals(2,gaps.get(1).path("currentRevision").asInt());
        send("POST",path+"/cancel",admin,null,409);
        send("POST",root,steward,Map.of("field","SERIAL","modelVersion",2,"requestKey","STALE"),409);
        var later=send("POST",root,admin,Map.of("field","SERIAL","modelVersion",1,"requestKey","AFTER"),200);
        String next=root+"/"+later.path("id").asText();
        send("POST",next+"/cancel",steward,null,403);
        send("POST",next+"/cancel",admin,null,200);
        assertEquals("CANCELLED",send("POST",next+"/step",steward,initial,200).path("state").asText());
        assertEquals(2,send("GET",root,reviewer,null,200).path("total").asInt());
    }

    @Test
    void modelImpactListsAllBlockersBeyondSamplesAndExplainsNarrowedRules() throws Exception {
        String d="IMPACTSCAN",root="/models/"+d;
        var old=List.of(Map.of("code","GRADE","title","品级","type","CHOICE","choices",List.of("A","B")),
                Map.of("code","LOAD","title","荷载","type","DECIMAL"));
        send("POST","/models",admin,Map.of("code",d,"title","质量扫描域","fields",old),200);
        for(int i=0;i<27;i++) {
            String code="P%02d".formatted(i);
            publish(create(d,code,"CREATE",0,Map.of("NAME",code,"GRADE","B","LOAD","9")));
            create(d,"D"+code,"CREATE",0,Map.of("NAME","在途"+code));
        }
        var fields=List.of(Map.of("code","GRADE","title","品级","type","CHOICE","choices",List.of("A")),
                Map.of("code","LOAD","title","荷载","type","DECIMAL","maximum","8"));
        var draft=Map.of("model",Map.of("code",d,"title","质量扫描域","version",1,"fields",fields),"reason","规范品级与荷载");
        String key="?token="+send("PUT",root+"/draft",admin,draft,200).path("token").asText();
        var summary=send("GET",root+"/impact"+key,admin,null,200);
        assertEquals(20,summary.path("records").size());
        assertEquals(27,summary.path("incompatible").asInt());
        var first=send("GET",root+"/impact/records"+key,admin,null,200);
        assertEquals(25,first.path("items").size());
        assertEquals("P24",first.path("nextCursor").asText());
        assertEquals(2,first.path("items").get(0).path("issues").size());
        var tail=send("GET",root+"/impact/records"+key+"&after=P24",admin,null,200);
        assertEquals("P25",tail.path("items").get(0).path("code").asText());
        assertTrue(tail.path("nextCursor").isNull());
        var pending=send("GET",root+"/impact/changes"+key+"&page=2",admin,null,200);
        assertEquals(27,pending.path("total").asInt());
        assertEquals(2,pending.path("items").size());
    }

    @Test
    void deliveryReplaysUntilOwnReceiptAndReportsRealDomainLag() throws Exception {
        String d="DELIVERYFLOW",poll="/integrations/feed/poll?domain="+d,ack="/integrations/feed/receipt?domain="+d;
        String monitor="/feed-monitor?domain="+d;
        send("POST","/models",admin,Map.of("code",d,"title","分发验收","fields",List.of()),200);
        createAccount("delivery.a","CONSUMER",d,"");
        createAccount("delivery.b","CONSUMER",d,"");
        String a=login("delivery.a"),b=login("delivery.b");
        assertTrue(send("GET",monitor,admin,null,200).path("items").get(0).path("backlog").isNull());
        assertTrue(send("POST",poll,a,null,200).path("receipt").isNull());
        publish(create(d,"D1","CREATE",0,Map.of("NAME","分发一")));
        publish(create("ORG","GAP-DEL","CREATE",0,Map.of("NAME","其他域插入","TYPE","公司")));
        var second=create(d,"D2","CREATE",0,Map.of("NAME","分发二"));
        publish(second);
        var f1=client.sendAsync(request("POST",poll+"&limit=1",a,null),HttpResponse.BodyHandlers.ofString());
        var f2=client.sendAsync(request("POST",poll+"&limit=1",a,null),HttpResponse.BodyHandlers.ofString());
        var first=f1.get();
        assertEquals(200,first.statusCode());
        assertEquals(200,f2.get().statusCode());
        var page=mapper.readTree(first.body());
        assertEquals(page,mapper.readTree(f2.get().body()));
        String id=page.path("receipt").asText();
        long end=page.path("items").get(0).path("eventId").asLong();
        assertEquals(1,page.path("items").size());
        send("POST",poll+"&limit=0",a,null,400);
        send("POST",poll,admin,null,403);
        send("POST",poll,consumer,null,403);
        send("GET",monitor,steward,null,403);
        send("POST",poll,b,null,200);
        var success=Map.of("receipt",id,"result","APPLIED");
        send("POST",ack,b,success,409);
        send("POST",ack,admin,success,403);
        var failure=Map.of("receipt",id,"result","DATA_INVALID");
        send("POST",ack,a,failure,200);
        send("POST",ack,a,failure,200);
        var row=send("GET",monitor,admin,null,200).path("items").get(0);
        assertEquals(2,row.path("backlog").asInt());
        assertEquals("DATA_INVALID",row.path("error_code").asText());
        assertEquals(page,send("POST",poll+"&limit=200",a,null,200));
        assertEquals(end,send("POST",ack,a,success,200).path("confirmedCursor").asLong());
        var next=send("POST",poll,a,null,200);
        assertEquals(second.path("id"),next.path("items").get(0).path("changeId"));
        send("POST",ack,a,success,200);
        send("POST",ack,a,failure,409);
        send("POST",ack,a,Map.of("receipt",next.path("receipt").asText(),"result","APPLIED"),200);
        assertTrue(send("POST",poll,a,null,200).path("receipt").isNull());
        var state=send("GET",monitor,admin,null,200).path("items");
        assertEquals(0,state.get(0).path("backlog").asLong());
        assertTrue(state.get(0).path("error_code").isNull());
        assertEquals(2,state.get(1).path("backlog").asLong());
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM mdm_audit WHERE object_id=?",Integer.class,id));
    }

    private static Map<String,Object> row(String external,String code,String name,String field,String value) {
        return Map.of("externalCode",external,"businessCode",code,"values",
                field.equals("NAME") ? Map.of("NAME",name) : Map.of("NAME",name,field,value));
    }

    private void createAccount(String name, String role, String scope, String source) throws Exception {
        send("POST","/accounts",admin,Map.of("username",name,"password",PASSWORD,"role",role,"scope",scope,"sourceScope",source),200);
    }

    private String login(String name) throws Exception {
        return send("POST","/login",null,Map.of("username",name,"password",PASSWORD),200).path("token").asText();
    }

    private int status(String method,String path,String token,Object data) throws Exception {
        return client.send(request(method,path,token,data),HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    private JsonNode send(String method,String path,String token,Object data,int status) throws Exception {
        var result=client.send(request(method,path,token,data),HttpResponse.BodyHandlers.ofString());
        assertEquals(status,result.statusCode(),path+" => "+result.body());
        return result.body().isEmpty()?mapper.createObjectNode():mapper.readTree(result.body());
    }

    private HttpRequest request(String method,String path,String token,Object data) {
        var builder=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api"+path)).timeout(Duration.ofSeconds(20));
        if(token!=null) {
            builder.header("Authorization","Bearer "+token);
        }
        if(data!=null) {
            builder.header("Content-Type","application/json");
        }
        return builder.method(method,data==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(data))).build();
    }
}
