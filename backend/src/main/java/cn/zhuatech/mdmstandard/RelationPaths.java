package cn.zhuatech.mdmstandard;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import static cn.zhuatech.mdmstandard.AccessService.*;
import static cn.zhuatech.mdmstandard.MdmException.*;
import static cn.zhuatech.mdmstandard.MdmStore.*;
import static cn.zhuatech.mdmstandard.MdmTypes.*;

/** 上海如静知华信息科技有限公司 · 基于已发布引用索引逐层核对影响范围，不穿过不可见域。 */
@Service
public class RelationPaths {
    private static final int RECORD_LIMIT=100;
    private static final int EDGE_LIMIT=240;
    public record Record(String domain,String code,String name,int revision) { }
    public record Step(String sourceDomain,String sourceCode,String field,String targetDomain,String targetCode) { }
    public record Hit(Record record,int distance,List<Step> path) { }
    public record Result(Record root,String direction,int depth,int recordLimit,boolean truncated,List<Hit> items) { }
    private record Edge(String prior,String next,Record record,Step step) { }
    private final MdmStore db;
    private final ModelService models;
    public RelationPaths(MdmStore db,ModelService models) { this.db=db;this.models=models; }

    /** 每层一次有界结果查询，权限在数据库过滤。每个对象仅展示一条最短可见路径。 */
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Result trace(Actor a,String requested,String business,String direction,int depth) {
        browserRole(a);
        String scope=domain(a,requested);
        require(direction!=null && Set.of("INBOUND","OUTBOUND").contains(direction),"方向需为 INBOUND 或 OUTBOUND");
        require(depth>=1 && depth<=3,"请选择 1 至 3 层引用");
        Master m=models.find(scope,code(business,64));
        if(m==null) {
            throw missing("档案不存在");
        }
        conflict("ACTIVE".equals(m.status()),"只能查看生效档案的现行引用");
        Record root=new Record(scope,m.code(),m.name(),m.revision());
        var seen=new LinkedHashMap<String,List<Step>>();seen.put(m.id(),List.of());
        List<String> frontier=List.of(m.id());
        var hits=new ArrayList<Hit>();boolean limited=false;
        int budget=EDGE_LIMIT;
        for(int n=1;n<=depth&&!frontier.isEmpty()&&!limited;n++) {
            var next=new ArrayList<String>();
            var edges=edges(a,frontier,"INBOUND".equals(direction),budget+1);
            for(var edge:edges) {
                if(budget==0) { limited=true;break; }
                budget--;
                if(seen.containsKey(edge.next())) { continue; }
                if(hits.size()==RECORD_LIMIT) { limited=true;break; }
                var path=new ArrayList<>(seen.get(edge.prior()));path.add(edge.step());
                seen.put(edge.next(),path);next.add(edge.next());
                hits.add(new Hit(edge.record(),n,path));
            }
            frontier=next;
        }
        return new Result(root,direction,depth,RECORD_LIMIT,limited,hits);
    }
    private List<Edge> edges(Actor actor,List<String> prior,boolean inbound,int limit) {
        String source=inbound?"n":"p",target=inbound?"p":"n";
        // 方向只在两个固定 SQL 别名之间选择，业务编码、权限、界限均绑定参数。
        String sql="""
                SELECT p.id,n.id,n.domain_code,n.business_code,n.display_name,n.revision,
                %s.domain_code,%s.business_code,r.field_code,%s.domain_code,%s.business_code
                FROM mdm_reference r JOIN mdm_master %s ON %s.id=r.master_id JOIN mdm_master %s ON %s.id=r.target_id
                WHERE p.id IN (%s) AND p.lifecycle='ACTIVE' AND n.lifecycle='ACTIVE'
                """.formatted(source,source,target,target,source,source,target,target,String.join(",",Collections.nCopies(prior.size(),"?")));
        List<Object> args=new ArrayList<>(prior);
        if(actor.scope()!=null) {
            sql+=" AND p.domain_code=? AND n.domain_code=?";
            args.add(actor.scope());args.add(actor.scope());
        }
        args.add(limit);
        return db.jdbc.query(sql+" ORDER BY n.domain_code,n.business_code,p.domain_code,p.business_code,r.field_code LIMIT ?",
                (r,n)->new Edge(r.getString(1),r.getString(2),new Record(r.getString(3),r.getString(4),r.getString(5),r.getInt(6)),
                        new Step(r.getString(7),r.getString(8),r.getString(9),r.getString(10),r.getString(11))),args.toArray());
    }
}
