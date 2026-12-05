package cn.zhuatech.mdmstandard;

import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.junit.jupiter.api.Assertions.*;

/** 只使用测试临时目录。验证成功、错误与文件占用三条路径不修改源件。 */
class RestoreAuditTest {
    @TempDir Path temp;
    @Test
    void verifiesOnlyIndependentCopyAndRefusesInconsistentOrLockedInput() throws Exception {
        var url="jdbc:h2:file:"+temp.resolve("fixture")+";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
        Flyway.configure().dataSource(url,"sa","").target("16").load().migrate();
        Path db=temp.resolve("fixture.mv.db");byte[] original=Files.readAllBytes(db);
        var ok=RestoreAudit.verifyFile(db,"sa","");
        assertEquals("16",ok.from());assertEquals("19",ok.to());assertEquals(0,ok.masters());
        assertArrayEquals(original,Files.readAllBytes(db));
        try(var channel=FileChannel.open(db,StandardOpenOption.WRITE);var lock=channel.lock()){
            assertTrue(lock.isValid());assertThrows(java.nio.channels.OverlappingFileLockException.class,()->RestoreAudit.verifyFile(db,"sa",""));
        }
        var jdbc=new JdbcTemplate(new DriverManagerDataSource(url,"sa",""));
        jdbc.update("INSERT INTO mdm_master(id,domain_code,business_code,display_name,normalized_name,lifecycle,revision,payload_json,updated_at) VALUES(?,'CUSTOMER','OLD','旧档','old','ACTIVE',1,?,1)",java.util.UUID.randomUUID().toString(),"{\"NAME\":\"旧档\"}");
        byte[] damaged=Files.readAllBytes(db);
        assertThrows(IllegalStateException.class,()->RestoreAudit.verifyFile(db,"sa",""));
        assertArrayEquals(damaged,Files.readAllBytes(db));
    }
    @Test
    void checksSearchProjectionContentNotJustCount() {
        String url="jdbc:h2:mem:restore_idx;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        Flyway.configure().dataSource(url,"sa","").load().migrate();
        var db=new JdbcTemplate(new DriverManagerDataSource(url,"sa",""));
        String id=java.util.UUID.randomUUID().toString();
        db.update("INSERT INTO mdm_master(id,domain_code,business_code,display_name,normalized_name,lifecycle,revision,payload_json,updated_at) VALUES(?,'MATERIAL','TEST','测试','test','ACTIVE',1,?,1)",id,"{\"NAME\":\"测试\",\"UNIT\":\"件\"}");
        assertThrows(IllegalStateException.class,()->RestoreAudit.verifyIndex(db));
        db.update(SearchIndexV1.INSERT,id,"MATERIAL","UNIT",MdmStore.digest("件"),null,null);
        assertEquals(1,RestoreAudit.verifyIndex(db));
        db.update("UPDATE mdm_field_index SET exact_hash=?",MdmStore.digest("套"));
        assertThrows(IllegalStateException.class,()->RestoreAudit.verifyIndex(db));
    }
}
