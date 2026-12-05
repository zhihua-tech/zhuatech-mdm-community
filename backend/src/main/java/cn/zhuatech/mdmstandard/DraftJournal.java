package cn.zhuatech.mdmstandard;

import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import static cn.zhuatech.mdmstandard.AccessService.*;
import static cn.zhuatech.mdmstandard.MdmException.*;
import static cn.zhuatech.mdmstandard.MdmStore.*;
import static cn.zhuatech.mdmstandard.MdmTypes.*;

/** 上海如静知华信息科技有限公司 · 模型草稿收据与状态，不能通过历史收据重新办理或发布。 */
@Service
public class DraftJournal {
    public record Entry(long number,Long previous,int baseVersion,String reason,String savedBy,Long savedAt,
                        String outcome,String closedBy,Long closedAt,Integer publishedVersion) { }
    public record Review(Entry selected,Entry previous,List<ModelDiff.Delta> differences,Model definition) { }
    private record Receipt(long number,String chain) { }
    private record Frozen(Entry entry,Model definition) { }
    private final MdmStore db;
    private final ModelService models;
    public DraftJournal(MdmStore db,ModelService models) {this.db=db;this.models=models;}

    /** 由模型写事务调用：定义只插入一次，原收据仅允许登记一次办结结果。 */
    void saved(String who,String domain,String previous,String token,int version,String title,String json,String nameRule,String reason) {
        Receipt old=previous==null?null:close(who,domain,previous,"REPLACED",null);
        db.jdbc.update("""
                INSERT INTO mdm_model_draft_journal(domain_code,chain_id,previous_no,draft_token,base_version,title,schema_json,
                name_rule,reason,saved_by,saved_at,outcome) VALUES(?,?,?,?,?,?,?,?,?,?,?,'OPEN')
                """,domain,old==null?id():old.chain(),old==null?null:old.number(),token,version,title,json,nameRule,reason,who,now());
    }
    void finish(String who,String domain,String token,Integer published) {
        close(who,domain,token,published==null?"DISCARDED":"PUBLISHED",published);
    }
    private Receipt close(String who,String domain,String token,String state,Integer published) {
        var prior=db.first("SELECT entry_no,chain_id FROM mdm_model_draft_journal WHERE domain_code=? AND draft_token=? AND outcome='OPEN'",
                (r,n)->new Receipt(r.getLong(1),r.getString(2)),domain,token);
        conflict(prior!=null,"草稿收据不一致，未执行操作");
        int updated=db.jdbc.update("UPDATE mdm_model_draft_journal SET outcome=?,closed_by=?,closed_at=?,published_version=? WHERE entry_no=? AND outcome='OPEN'",
                state,who,now(),published,prior.number());
        conflict(updated==1,"草稿收据已办结");
        return prior;
    }
    private static Entry entry(java.sql.ResultSet r) throws java.sql.SQLException {
        return new Entry(r.getLong("entry_no"),r.getObject("previous_no",Long.class),r.getInt("base_version"),
                r.getString("reason"),r.getString("saved_by"),r.getObject("saved_at",Long.class),r.getString("outcome"),
                r.getString("closed_by"),r.getObject("closed_at",Long.class),r.getObject("published_version",Integer.class));
    }
    private String admin(Actor a,String d) {
        allow(a,Role.ADMIN);
        return domain(a,d);
    }
    @Transactional(readOnly=true)
    public Page<Entry> list(Actor actor,String d,int page,Integer published) {
        String scope=admin(actor,d);
        require(page>=1 && page<=10000 && (published==null || published>0),"页码或模型版本无效");
        models.model(scope);
        String where=" WHERE domain_code=?";
        var args=new java.util.ArrayList<Object>(List.of(scope));
        if(published!=null) {
            models.modelAt(scope,published);
            where+=" AND chain_id=(SELECT chain_id FROM mdm_model_draft_journal WHERE domain_code=? AND published_version=?)";
            args.add(scope);args.add(published);
        }
        long count=db.count("SELECT COUNT(*) FROM mdm_model_draft_journal"+where,args.toArray());
        args.add((page-1)*25);
        var rows=db.jdbc.query("""
                SELECT entry_no,previous_no,base_version,reason,saved_by,saved_at,outcome,closed_by,closed_at,published_version
                FROM mdm_model_draft_journal
                """+where+" ORDER BY entry_no DESC LIMIT 25 OFFSET ?",(r,n)->entry(r),args.toArray());
        return new Page<>(rows,count,page,25);
    }
    private Frozen frozen(String scope,long number) {
        var frozen=db.first("SELECT * FROM mdm_model_draft_journal WHERE domain_code=? AND entry_no=?",
                (r,n)->new Frozen(entry(r),new Model(scope,r.getString("title"),db.read(r.getString("schema_json"),new TypeReference<>(){}),
                        r.getInt("base_version"),NameRule.valueOf(r.getString("name_rule")))),scope,number);
        if(frozen==null) {
            throw missing("草稿留档不存在或不可见");
        }
        return frozen;
    }
    /** 首次保存对比当时已发布基准；同一链中的下一次保存必须与上一张收据比较。 */
    @Transactional(readOnly=true)
    public Review detail(Actor actor,String d,long number) {
        String scope=admin(actor,d);
        var snapshot=frozen(scope,number);
        var previous=snapshot.entry().previous()==null?null:frozen(scope,snapshot.entry().previous());
        var base=previous==null?models.modelAt(scope,snapshot.entry().baseVersion()):previous.definition();
        return new Review(snapshot.entry(),previous==null?null:previous.entry(),ModelDiff.compare(base,snapshot.definition()),snapshot.definition());
    }
}
