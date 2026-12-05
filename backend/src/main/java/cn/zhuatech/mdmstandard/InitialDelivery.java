package cn.zhuatech.mdmstandard;

import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static cn.zhuatech.mdmstandard.AccessService.*;
import static cn.zhuatech.mdmstandard.MdmException.*;
import static cn.zhuatech.mdmstandard.MdmStore.*;
import static cn.zhuatech.mdmstandard.MdmTypes.*;

/** 上海如静知华信息科技有限公司 · 首次订阅按固定截点取每个编码最后一版，末页确认与启用增量同事务。 */
@Service
public class InitialDelivery {
    public record Progress(String runId,long cutoff,long applied,boolean complete) { }
    public record Batch(Progress progress,String receipt,boolean lastPage,List<Publication> items) { }
    private record Run(String id,long cutoff,String after,long applied,boolean complete,String last,String pending,
                       int limit,int count,String end,boolean tail,String error) {
        Progress progress() { return new Progress(id,cutoff,applied,complete); }
    }
    private final AccessService access;
    private final MdmStore db;
    private final DeliveryService delivery;
    private final IntegrationService integration;
    public InitialDelivery(AccessService access,MdmStore db,DeliveryService delivery,IntegrationService integration) {
        this.access=access;this.db=db;this.delivery=delivery;this.integration=integration;
    }
    private String lock(Actor a,String requested) {
        access.requireAddon("CHANGE_FEED");
        allow(a,Role.CONSUMER);
        String scope=domain(a,requested);
        delivery.lockAccount(a,scope);
        return scope;
    }
    private Run run(Actor a,String scope) {
        return db.first("""
                SELECT run_id,cutoff,after_code,applied_count,finished_at,last_receipt,pending_id,pending_limit,pending_count,
                pending_after,pending_final,error_code FROM mdm_feed_initial WHERE username=? AND domain_code=?
                """,(r,n)->new Run(r.getString(1),r.getLong(2),r.getString(3),r.getLong(4),r.getObject(5)!=null,r.getString(6),
                r.getString(7),r.getInt(8),r.getInt(9),r.getString(10),r.getBoolean(11),r.getString(12)),a.username(),scope);
    }
    @Transactional(rollbackFor=Exception.class)
    public Batch poll(Actor a,String requested,int limit) {
        String scope=lock(a,requested);
        require(limit>=1 && limit<=200,"每页限 1 至 200 个编码");
        Run r=run(a,scope);
        if(r==null) {
            conflict(db.count("SELECT COUNT(*) FROM mdm_feed_checkpoint WHERE username=? AND domain_code=?",a.username(),scope)==0,
                    "已有增量订阅记录，不能用首次复制覆盖；独立目标请使用新订阅账号");
            // 所有档案发布在同一写门闩下依次提交，所以不可能在截点后补提交一个更小的发布号。
            long cutoff=db.count("SELECT COALESCE(MAX(event_id),0) FROM mdm_publication WHERE domain_code=?",scope);
            String id=id();
            db.jdbc.update("INSERT INTO mdm_feed_initial(username,domain_code,run_id,cutoff,started_at) VALUES(?,?,?,?,?)",
                    a.username(),scope,id,cutoff,now());
            db.audit(a.username(),"FEED_INIT_START",id,scope+" · "+cutoff);
            r=run(a,scope);
        }
        if(r.complete()) {
            return new Batch(r.progress(),null,true,List.of());
        }
        int size=r.pending()==null?limit:r.limit();
        var selected=integration.snapshot(scope,r.after(),r.cutoff(),size+1);
        boolean tail=selected.size()<=size;
        var items=List.copyOf(selected.subList(0,Math.min(size,selected.size())));
        String end=items.isEmpty()?r.after():items.getLast().code();
        if(r.pending()!=null) {
            conflict(r.count()==items.size() && end.equals(r.end()) && r.tail()==tail,"初始化快照与发放凭据不一致");
            return new Batch(r.progress(),r.pending(),tail,items);
        }
        String receipt=id();
        db.jdbc.update("""
                UPDATE mdm_feed_initial SET pending_id=?,pending_limit=?,pending_count=?,pending_after=?,pending_final=?
                WHERE run_id=?
                """,receipt,size,items.size(),end,tail,r.id());
        return new Batch(r.progress(),receipt,tail,items);
    }
    @Transactional(rollbackFor=Exception.class)
    public Progress reply(Actor a,String requested,DeliveryService.Reply input) {
        String scope=lock(a,requested);
        require(input!=null && input.receipt()!=null && input.receipt().length()==36 && input.result()!=null &&
                Set.of("APPLIED","TARGET_UNAVAILABLE","DATA_INVALID","TARGET_REJECTED").contains(input.result()),"初始化回执无效");
        Run r=run(a,scope);
        conflict(r!=null,"尚未领取初始化数据");
        boolean ok="APPLIED".equals(input.result());
        if(ok && input.receipt().equals(r.last())) {
            return r.progress();
        }
        conflict(input.receipt().equals(r.pending()),"回执不属于当前初始化页");
        if(!ok) {
            if(!input.result().equals(r.error())) {
                db.jdbc.update("UPDATE mdm_feed_initial SET error_code=? WHERE run_id=?",input.result(),r.id());
                db.audit(a.username(),"FEED_INIT_FAILURE",r.id(),scope+" · "+input.result());
            }
            return r.progress();
        }
        long time=now();
        db.jdbc.update("""
                UPDATE mdm_feed_initial SET applied_count=applied_count+pending_count,after_code=pending_after,last_receipt=pending_id,
                pending_id=NULL,pending_limit=NULL,pending_count=NULL,pending_after=NULL,pending_final=NULL,error_code=NULL,finished_at=?
                WHERE run_id=?
                """,r.tail()?Long.valueOf(time):null,r.id());
        if(r.tail()) {
            db.jdbc.update("INSERT INTO mdm_feed_checkpoint(username,domain_code,ack_cursor,ack_at) VALUES(?,?,?,?)",
                    a.username(),scope,r.cutoff(),time);
            db.audit(a.username(),"FEED_INIT_COMPLETE",r.id(),scope+" · "+r.cutoff()+" · "+(r.applied()+r.count()));
        }
        return run(a,scope).progress();
    }
}
