package cn.zhuatech.mdmstandard;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static cn.zhuatech.mdmstandard.AccessService.*;
import static cn.zhuatech.mdmstandard.MdmException.*;
import static cn.zhuatech.mdmstandard.MdmStore.*;
import static cn.zhuatech.mdmstandard.MdmTypes.*;

/** 上海如静知华信息科技有限公司 · 根据当前模型的自引用字段浏览生效层级，不另存组织树。 */
@Service
public class HierarchyService {
    static final int MAX_EDGES=100;
    public record Crumb(String code,String name,int revision) { }
    public record Node(String code,String name,int revision,boolean hasChildren) { }
    public record Branch(String field,String title,List<Crumb> path,List<Node> items,String nextCursor) { }
    private final MdmStore db;
    private final ModelService models;
    public HierarchyService(MdmStore db,ModelService models) {
        this.db=db;
        this.models=models;
    }

    /** 分层索引与发布一起更新。只查同域、同一个父字段；不将跨域“负责组织”算作下级。 */
    @Transactional(readOnly=true)
    public Branch branch(Actor a,String requested,String parent,String after) {
        browserRole(a);
        String scope=domain(a,requested);
        Field field=models.model(scope).fields().stream().filter(f->scope.equals(f.referenceDomain())).findFirst().orElse(null);
        require(field!=null,"当前数据域未配置同域上级字段");
        String cursor=after.isEmpty()?"":code(after,64);
        Master selected=parent.isEmpty()?null:models.active(scope,code(parent,64));
        if(!parent.isEmpty() && selected==null) {
            throw missing("上级档案不存在或已失效");
        }
        List<Crumb> path=new ArrayList<>();
        var visited=new HashSet<String>();
        for(Master node=selected;node!=null;) {
            conflict(visited.add(node.code()) && path.size()<=MAX_EDGES,"当前层级无法完整追溯，请核对上级关系");
            path.add(new Crumb(node.code(),node.name(),node.revision()));
            String upper=node.values().get(field.code());
            node=upper==null?null:models.active(scope,upper);
            conflict(upper==null || node!=null,"上级档案已不生效");
        }
        Collections.reverse(path);
        String filter=selected==null?"NOT EXISTS (SELECT 1 FROM mdm_reference r WHERE r.master_id=m.id AND r.field_code=?)"
                :"EXISTS (SELECT 1 FROM mdm_reference r WHERE r.master_id=m.id AND r.field_code=? AND r.target_id=?)";
        var args=new ArrayList<Object>(List.of(field.code(),scope,cursor,field.code()));
        if(selected!=null) {
            args.add(selected.id());
        }
        var children=db.jdbc.query("""
                SELECT m.business_code,m.display_name,m.revision,
                EXISTS(SELECT 1 FROM mdm_reference r JOIN mdm_master c ON c.id=r.master_id
                       WHERE r.target_id=m.id AND r.field_code=? AND c.domain_code=m.domain_code AND c.lifecycle='ACTIVE') AS has_children
                FROM mdm_master m WHERE m.domain_code=? AND m.lifecycle='ACTIVE' AND m.business_code>? AND
                """+filter+" ORDER BY m.business_code LIMIT 26",
                (r,n)->new Node(r.getString(1),r.getString(2),r.getInt(3),r.getBoolean(4)),args.toArray());
        return new Branch(field.code(),field.title(),path,children.stream().limit(25).toList(),
                children.size()>25?children.get(24).code():null);
    }

    /** 只沿上级索引向下，命中越界层即拒绝；无需把整棵树加载到 Java 堆。 */
    static boolean exceedsBelow(MdmStore db,String root,String domain,String field,int remaining) {
        return db.count("""
                WITH RECURSIVE branch(node_id,depth_no) AS (
                  SELECT id,0 FROM mdm_master WHERE id=?
                  UNION ALL
                  SELECT c.id,b.depth_no+1 FROM branch b JOIN mdm_reference r ON r.target_id=b.node_id
                  JOIN mdm_master c ON c.id=r.master_id AND c.domain_code=? AND c.lifecycle='ACTIVE'
                  WHERE r.field_code=? AND b.depth_no<=?
                ) SELECT COUNT(*) FROM branch WHERE depth_no>?
                """,root,domain,field,remaining,remaining)>0;
    }
}
