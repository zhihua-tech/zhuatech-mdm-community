package cn.zhuatech.mdmstandard;

import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static cn.zhuatech.mdmstandard.AccessService.*;
import static cn.zhuatech.mdmstandard.MdmException.*;
import static cn.zhuatech.mdmstandard.MdmStore.*;
import static cn.zhuatech.mdmstandard.MdmTypes.*;

/** 上海如静知华信息科技有限公司 · 同名档案人工排除及重新核对。 */
@Service
public class MatchReview {
    private final MdmStore db;
    private final ModelService models;
    public MatchReview(MdmStore db,ModelService models) {
        this.db=db;
        this.models=models;
    }
    public record Pair(String a,String b,int aRevision,int bRevision,String reason) { }
    public record Reset(String reason) { }

    // m 和 p 均为当前黄金档案。双向判定只覆盖这两个版本，不向第三条档案传递。
    static final String UNRESOLVED = """
        NOT EXISTS (SELECT 1 FROM mdm_match_exclusion x WHERE x.domain_code=m.domain_code AND x.reset_at IS NULL AND (
          (x.a_code=m.business_code AND x.a_revision=m.revision AND x.b_code=p.business_code AND x.b_revision=p.revision)
          OR (x.a_code=p.business_code AND x.a_revision=p.revision AND x.b_code=m.business_code AND x.b_revision=m.revision)))
        """;
    static final String PEERS = """
        SELECT 1 FROM mdm_master p WHERE p.domain_code=m.domain_code AND p.lifecycle='ACTIVE'
        AND p.normalized_name=m.normalized_name AND p.business_code<>m.business_code AND
        """+UNRESOLVED;

    static boolean excluded(MdmStore db,Master a,Master b) {
        return db.count("""
            SELECT COUNT(*) FROM mdm_match_exclusion WHERE domain_code=? AND reset_at IS NULL AND (
              (a_code=? AND a_revision=? AND b_code=? AND b_revision=?) OR
              (a_code=? AND a_revision=? AND b_code=? AND b_revision=?))
            """,a.domain(),a.code(),a.revision(),b.code(),b.revision(),b.code(),b.revision(),a.code(),a.revision())>0;
    }
    @Transactional
    public void exclude(Actor actor,String requested,Pair pair) {
        allow(actor,Role.ADMIN,Role.STEWARD);
        String domain=domain(actor,requested);
        require(pair!=null,"缺少档案对");
        String a=code(pair.a(),64),b=code(pair.b(),64),why=required(pair.reason(),500,"核对依据");
        require(!a.equals(b),"不能排除自身");
        db.lockWrites();
        Master first=models.active(domain,a),second=models.active(domain,b);
        conflict(first!=null && second!=null && first.revision()==pair.aRevision() && second.revision()==pair.bRevision(),"档案已变化，请重新核对");
        NameRule rule=models.model(domain).nameRule();
        conflict(rule.key(first.name()).equals(rule.key(second.name())),"按当前名称规则，这两条档案已不是候选");
        conflict(!excluded(db,first,second),"此档案对已排除");
        String id=id();
        db.jdbc.update("""
            INSERT INTO mdm_match_exclusion(id,domain_code,a_code,b_code,a_revision,b_revision,reason,decided_by,decided_at)
            VALUES(?,?,?,?,?,?,?,?,?)
            """,id,domain,a,b,first.revision(),second.revision(),why,actor.username(),now());
        db.audit(actor.username(),"MATCH_EXCLUDE",id,why);
    }
    public Page<Map<String,Object>> history(Actor actor,String requested,int page) {
        browserRole(actor);
        String scope=domain(actor,requested);
        require(page>=1 && page<=10000,"页码无效");
        var list=db.jdbc.queryForList("""
            SELECT x.*,CASE WHEN x.reset_at IS NOT NULL THEN 'RESET'
              WHEN a.revision<>x.a_revision OR b.revision<>x.b_revision THEN 'STALE' ELSE 'ACTIVE' END AS status
            FROM mdm_match_exclusion x JOIN mdm_master a ON a.domain_code=x.domain_code AND a.business_code=x.a_code
            JOIN mdm_master b ON b.domain_code=x.domain_code AND b.business_code=x.b_code
            WHERE x.domain_code=? ORDER BY x.decided_at DESC,x.id DESC LIMIT 25 OFFSET ?
            """,scope,(page-1)*25);
        return new Page<>(list,db.count("SELECT COUNT(*) FROM mdm_match_exclusion WHERE domain_code=?",scope),page,25);
    }
    @Transactional
    public void reset(Actor actor,String requested,String id,Reset input) {
        allow(actor,Role.ADMIN,Role.STEWARD);
        String scope=domain(actor,requested);
        String why=required(input==null?null:input.reason(),500,"恢复原因");
        db.lockWrites();
        conflict(db.jdbc.update("""
            UPDATE mdm_match_exclusion SET reset_by=?,reset_at=?,reset_reason=? WHERE domain_code=? AND id=? AND reset_at IS NULL
            """,actor.username(),now(),why,scope,id)==1,"判定不存在或已恢复");
        db.audit(actor.username(),"MATCH_RESET",id,why);
    }
}
