package cn.zhuatech.mdmstandard;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static cn.zhuatech.mdmstandard.AccessService.*;
import static cn.zhuatech.mdmstandard.MdmException.*;
import static cn.zhuatech.mdmstandard.MdmStore.*;
import static cn.zhuatech.mdmstandard.MdmTypes.*;

/** 上海如静知华信息科技有限公司 · 下游确认进度与重投；不代替目标库事务。 */
@Service
public class DeliveryService {
    public record Delivery(long confirmedCursor,String receipt,List<Publication> items) { }
    public record Reply(String receipt,String result) { }
    private record Position(long cursor,String last,String pending,int size,long end,String error) { }
    private static final Set<String> RESULTS=Set.of("APPLIED","TARGET_UNAVAILABLE","DATA_INVALID","TARGET_REJECTED");
    private final MdmStore db;
    private final AccessService access;
    private final IntegrationService integration;
    public DeliveryService(MdmStore db,AccessService access,IntegrationService integration) {
        this.db=db;
        this.access=access;
        this.integration=integration;
    }

    /** 锁定单一订阅方；避免重复领取不同批次，同时不占用主数据写门闩。 */
    void lockAccount(Actor actor,String scope) {
        String account=db.first("""
                SELECT username FROM mdm_account WHERE username=? AND domain_scope=? AND role_code='CONSUMER'
                AND enabled=TRUE FOR UPDATE
                """,(rs,n)->rs.getString(1),actor.username(),scope);
        if(account==null) {
            throw forbidden("订阅账号已停用或数据域不符");
        }
    }
    private Position lock(Actor actor,String scope) {
        lockAccount(actor,scope);
        return db.first("""
                SELECT ack_cursor,last_receipt,pending_id,pending_count,pending_end,error_code
                FROM mdm_feed_checkpoint WHERE username=? AND domain_code=?
                """,(rs,n)->new Position(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getInt(4),rs.getLong(5),rs.getString(6)),
                actor.username(),scope);
    }

    @Transactional(rollbackFor=Exception.class)
    public Delivery poll(Actor actor,String requested,int limit) {
        access.requireAddon("CHANGE_FEED");
        allow(actor,Role.CONSUMER);
        String scope=domain(actor,requested);
        require(limit>=1 && limit<=200,"每批限 1 至 200 条事件");
        Position position=lock(actor,scope);
        conflict(db.count("SELECT COUNT(*) FROM mdm_feed_initial WHERE username=? AND domain_code=? AND finished_at IS NULL",
                actor.username(),scope)==0,"请先应用并确认全部初始化档案");
        if(position==null) {
            db.jdbc.update("INSERT INTO mdm_feed_checkpoint(username,domain_code) VALUES(?,?)",actor.username(),scope);
            position=new Position(0,null,null,0,0,null);
        }
        var events=integration.publications(scope,position.cursor(),position.pending()==null?limit:position.size());
        if(position.pending()!=null) {
            conflict(events.size()==position.size() && events.getLast().eventId()==position.end(),"发放事件与现有发布记录不一致");
            return new Delivery(position.cursor(),position.pending(),events);
        }
        if(events.isEmpty()) {
            return new Delivery(position.cursor(),null,events);
        }
        String receipt=id();
        db.jdbc.update("""
                UPDATE mdm_feed_checkpoint SET pending_id=?,pending_count=?,pending_end=?,issued_at=?
                WHERE username=? AND domain_code=?
                """,receipt,events.size(),events.getLast().eventId(),now(),actor.username(),scope);
        return new Delivery(position.cursor(),receipt,events);
    }

    @Transactional(rollbackFor=Exception.class)
    public Map<String,Long> reply(Actor actor,String requested,Reply reply) {
        access.requireAddon("CHANGE_FEED");
        allow(actor,Role.CONSUMER);
        String scope=domain(actor,requested);
        require(reply!=null && reply.receipt()!=null && reply.receipt().length()==36
                && reply.result()!=null && RESULTS.contains(reply.result()),"回执编号或处理结果无效");
        Position p=lock(actor,scope);
        conflict(p!=null,"尚未领取事件");
        boolean applied="APPLIED".equals(reply.result());
        if(applied && reply.receipt().equals(p.last())) {
            return Map.of("confirmedCursor",p.cursor());
        }
        conflict(reply.receipt().equals(p.pending()),"回执不属于当前待确认批次");
        if(applied) {
            db.jdbc.update("""
                    UPDATE mdm_feed_checkpoint SET ack_cursor=pending_end,last_receipt=pending_id,ack_at=?,
                    pending_end=NULL,pending_count=NULL,pending_id=NULL,issued_at=NULL,error_code=NULL
                    WHERE username=? AND domain_code=?
                    """,now(),actor.username(),scope);
        } else if(!reply.result().equals(p.error())) {
            db.jdbc.update("UPDATE mdm_feed_checkpoint SET error_code=? WHERE username=? AND domain_code=?",
                    reply.result(),actor.username(),scope);
        } else {
            return Map.of("confirmedCursor",p.cursor());
        }
        db.audit(actor.username(),applied?"FEED_ACK":"FEED_FAILURE",reply.receipt(),scope+" · "+p.cursor()+" → "+p.end()+" · "+reply.result());
        return Map.of("confirmedCursor",applied?p.end():p.cursor());
    }

    /** 旧游标客户端没有启用回执，显示未接入而非失败。积压按本域事件条数而非全局序号差计算。 */
    @Transactional(readOnly=true)
    public Page<Map<String,Object>> monitor(Actor actor,String requested,int page) {
        access.requireAddon("CHANGE_FEED");
        allow(actor,Role.ADMIN);
        String scope=domain(actor,requested);
        require(page>=1 && page<=10000,"页码无效");
        var rows=db.jdbc.queryForList("""
                SELECT a.username,a.enabled,c.ack_cursor,c.ack_at,c.pending_end,c.pending_count,c.issued_at,c.error_code,
                b.cutoff AS initial_cutoff,b.applied_count AS initial_applied,b.finished_at AS initial_finished,
                b.pending_count AS initial_pending,b.error_code AS initial_error,
                CASE WHEN c.username IS NULL THEN NULL ELSE
                (SELECT COUNT(*) FROM mdm_publication p WHERE p.domain_code=a.domain_scope AND p.event_id>c.ack_cursor)
                END AS backlog
                FROM mdm_account a LEFT JOIN mdm_feed_checkpoint c ON c.username=a.username AND c.domain_code=a.domain_scope
                LEFT JOIN mdm_feed_initial b ON b.username=a.username AND b.domain_code=a.domain_scope
                WHERE a.domain_scope=? AND a.role_code='CONSUMER' ORDER BY a.username LIMIT 25 OFFSET ?
                """,scope,(page-1)*25);
        return new Page<>(rows,db.count("SELECT COUNT(*) FROM mdm_account WHERE domain_scope=? AND role_code='CONSUMER'",scope),page,25);
    }
}
