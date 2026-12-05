package cn.zhuatech.mdmstandard;

import java.sql.DriverManager;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** 上海如静知华信息科技有限公司 · 从旧版真实表结构升级，不给存量草稿捏造保存人。 */
class DraftJournalMigrationTest {
    @Test
    void retainsExistingDraftWithUnknownAuthorAndNoInventedPast() throws Exception {
        String external=System.getenv("MDM_JOURNAL_MIGRATION_TEST_DB_URL");
        String url=external==null?"jdbc:h2:mem:draft_"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1":external;
        String user=external==null?"sa":System.getenv("MDM_TEST_DB_USER"),pass=external==null?"":System.getenv("MDM_TEST_DB_PASSWORD");
        // 仅用于全新一次性验收库；拒绝更新已有 Flyway 项目数据库。
        var flyway=Flyway.configure().dataSource(url,user,pass).target("13").load();
        assertNull(flyway.info().current(),"迁移验收需要全新的空库");
        flyway.migrate();
        try(var conn=DriverManager.getConnection(url,user,pass);var sql=conn.createStatement()) {
            sql.executeUpdate("INSERT INTO mdm_model(code,title,schema_json) VALUES('OLDMODEL','旧域','[]')");
            sql.executeUpdate("INSERT INTO mdm_model_history(domain_code,model_version,title,schema_json,reason) VALUES('OLDMODEL',1,'旧域','[]','早期版本')");
            sql.executeUpdate("INSERT INTO mdm_model_draft VALUES('OLDMODEL',1,'00000000-0000-0000-0000-000000000001','存量草稿','[]','待核对','EXACT')");
            Flyway.configure().dataSource(url,user,pass).target("14").load().migrate();
            try(var rows=sql.executeQuery("SELECT title,outcome,saved_at,saved_by,previous_no FROM mdm_model_draft_journal WHERE domain_code='OLDMODEL'")) {
                assertTrue(rows.next());assertEquals("存量草稿",rows.getString(1));assertEquals("OPEN",rows.getString(2));
                assertNull(rows.getObject(3));assertNull(rows.getObject(4));assertNull(rows.getObject(5));assertFalse(rows.next());
            }
            sql.executeUpdate("INSERT INTO mdm_account(username,password_hash,role_code,domain_scope,enabled) VALUES('old.recv','disabled','CONSUMER','OLDMODEL',FALSE)");
            sql.executeUpdate("INSERT INTO mdm_feed_checkpoint(username,domain_code,ack_cursor,pending_id,pending_end,pending_count) VALUES('old.recv','OLDMODEL',7,'00000000-0000-0000-0000-000000000042',13,2)");
            Flyway.configure().dataSource(url,user,pass).target("15").load().migrate();
            try(var rows=sql.executeQuery("SELECT c.ack_cursor,c.pending_end,c.pending_id,c.pending_count,b.run_id FROM mdm_feed_checkpoint c LEFT JOIN mdm_feed_initial b ON b.username=c.username AND b.domain_code=c.domain_code WHERE c.username='old.recv'")) {
                assertTrue(rows.next());assertEquals(7,rows.getLong(1));assertEquals(13,rows.getLong(2));
                assertEquals("00000000-0000-0000-0000-000000000042",rows.getString(3));
                assertEquals(2,rows.getInt(4));assertNull(rows.getString(5));assertFalse(rows.next());
            }
            Flyway.configure().dataSource(url,user,pass).target("16").load().migrate();
            String schema="[{\"code\":\"CAP\",\"title\":\"容量\",\"type\":\"DECIMAL\"},{\"code\":\"DAY\",\"title\":\"日期\",\"type\":\"DATE\"}]";
            try(var model=conn.prepareStatement("INSERT INTO mdm_model(code,title,schema_json) VALUES('OLDASSET','库存设备',?)")){
                model.setString(1,schema);model.executeUpdate();
            }
            try(var ins=conn.prepareStatement("INSERT INTO mdm_master(id,domain_code,business_code,display_name,normalized_name,lifecycle,revision,payload_json,updated_at) VALUES(?,'OLDASSET',?,'设备','fixture',?,7,?,123)")){
                for(int i=0;i<137;i++) {
                    ins.setString(1,UUID.randomUUID().toString());ins.setString(2,"ITEM-"+i);
                    ins.setString(3,i==0?"RETIRED":i==1?"MERGED":"ACTIVE");
                    ins.setString(4,i==0?"{\"NAME\":\"设备\"}":"{\"NAME\":\"设备\",\"CAP\":\"-1.200000\",\"DAY\":\"0999-01-01\"}");
                    ins.addBatch();
                }
                ins.executeBatch();
            }
            Flyway.configure().dataSource(url,user,pass).target("18").load().migrate();
            try(var totals=sql.executeQuery("SELECT COUNT(*),COUNT(DISTINCT master_id) FROM mdm_field_index WHERE domain_code='OLDASSET'")){
                assertTrue(totals.next());assertEquals(272,totals.getInt(1));assertEquals(136,totals.getInt(2));
            }
            try(var dates=sql.executeQuery("SELECT MIN(calendar_day),MIN(numeric_value) FROM mdm_field_index WHERE domain_code='OLDASSET'")){
                assertTrue(dates.next());assertEquals(java.time.LocalDate.parse("0999-01-01").toEpochDay(),dates.getInt(1));
                assertEquals(0,new java.math.BigDecimal("-1.2").compareTo(dates.getBigDecimal(2)));
            }
            try(var orig=sql.executeQuery("SELECT COUNT(*) FROM mdm_master WHERE domain_code='OLDASSET' AND revision=7 AND updated_at=123")){
                assertTrue(orig.next());assertEquals(137,orig.getInt(1));
            }
        }
    }
}
