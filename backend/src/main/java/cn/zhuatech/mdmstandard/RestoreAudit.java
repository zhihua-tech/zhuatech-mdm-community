package cn.zhuatech.mdmstandard;

import java.io.DataOutputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import static cn.zhuatech.mdmstandard.MdmTypes.Field;

/** 上海如静知华信息科技有限公司 · 离线验收只使用工具生成的恢复副本，不启动 Web、不签发会话。 */
public final class RestoreAudit {
    private RestoreAudit() { }
    private static final List<String> LEDGERS=List.of(
            "mdm_model ORDER BY code","mdm_model_history ORDER BY domain_code,model_version",
            "mdm_master ORDER BY id","mdm_change ORDER BY id","mdm_revision ORDER BY master_id,revision",
            "mdm_publication ORDER BY event_id","mdm_crosswalk ORDER BY source_code,domain_code,external_code",
            "mdm_reference ORDER BY master_id,field_code","mdm_audit ORDER BY event_id",
            "mdm_feed_checkpoint ORDER BY username,domain_code","mdm_feed_initial ORDER BY username,domain_code");

    public static void main(String[] args) {
        if(args.length!=2 || !"--backup".equals(args[0])) {
            throw new IllegalArgumentException("用法：--backup 已停机备份的文件.mv.db");
        }
        try {
            var report=verifyFile(Path.of(args[1]),System.getenv().getOrDefault("MDM_RESTORE_H2_USER","sa"),
                    System.getenv().getOrDefault("MDM_RESTORE_H2_PASSWORD",""));
            System.out.println("恢复核对通过："+report);
        } catch(Exception failure) {
            // JDBC 和反序列化异常可能携带档案原值：命令行不展开异常栈。
            String reason=failure instanceof IllegalStateException && failure.getClass()==IllegalStateException.class ?
                    failure.getMessage():failure.getClass().getSimpleName();
            System.err.println("恢复验证失败："+reason);
            System.exit(2);
        }
    }

    /** 独占写入中的 H2 文件不能获得共享锁；即使误传在线文件也不会以 JDBC 打开原件。 */
    static Report verifyFile(Path source,String user,String pass) throws Exception {
        if(!source.getFileName().toString().endsWith(".mv.db")||!Files.isRegularFile(source,LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalArgumentException("输入必须为停机备份的 H2 文件");
        }
        Path scratch=Files.createTempDirectory("zh-mdm-restore-",PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        try {
            Path restored=scratch.resolve("restored.mv.db");
            try(var channel=FileChannel.open(source,StandardOpenOption.READ);var lock=channel.tryLock(0,Long.MAX_VALUE,true)){
                if(lock==null){ throw new IllegalStateException("备份文件仍在使用中，已停止"); }
                Files.copy(source,restored);
                if(Files.mismatch(source,restored)!=-1){ throw new IllegalStateException("恢复副本与备份不符"); }
            }
            String target=scratch.toRealPath().resolve("restored").toString();
            if(target.contains(";")){throw new IllegalArgumentException("临时目录不可包含分号");}
            return verifyCopy("jdbc:h2:file:"+target+";IFEXISTS=TRUE;MODE=MySQL;DATABASE_TO_LOWER=TRUE",user,pass);
        } finally {
            // 只处理刚生成的私有目录中的直接文件，不追随链接，不接受外部清理目标。
            try(var children=Files.list(scratch)){for(Path child:children.toList()){Files.delete(child);}}
            Files.delete(scratch);
        }
    }
    public record Report(String from,String to,long masters,long versions,long events,long attributes){ }
    private static Report verifyCopy(String url,String user,String pass) throws Exception {
        var flyway=Flyway.configure().dataSource(url,user,pass).target("19").load();
        var current=flyway.info().current();
        if(current==null || !List.of("16","17","18","19").contains(current.getVersion().getVersion())){
            throw new IllegalStateException("此演练适用于 V16–V19 的备份");
        }
        String from=current.getVersion().getVersion();
        try(Connection conn=DriverManager.getConnection(url,user,pass)){
            byte[] before=fingerprint(conn,"19".equals(from));
            flyway.migrate();flyway.validate();
            if(!Arrays.equals(before,fingerprint(conn,"19".equals(from)))){throw new IllegalStateException("恢复前后核心业务台账不一致");}
            var db=new JdbcTemplate(new SingleConnectionDataSource(conn,true));
            check(db,"SELECT COUNT(*) FROM mdm_master m LEFT JOIN mdm_revision r ON r.master_id=m.id AND r.revision=m.revision WHERE r.master_id IS NULL OR r.lifecycle<>m.lifecycle OR r.payload_json<>m.payload_json","主档与现行版本不一致");
            check(db,"SELECT COUNT(*) FROM mdm_revision r JOIN mdm_master m ON m.id=r.master_id JOIN mdm_change c ON c.id=r.change_id LEFT JOIN mdm_publication p ON p.domain_code=m.domain_code AND p.business_code=m.business_code AND p.revision=r.revision WHERE c.lifecycle<>'PUBLISHED' OR p.event_id IS NULL OR r.lifecycle<>p.lifecycle OR r.payload_json<>p.payload_json","审批、档案版本和发布事件不一致");
            check(db,"SELECT COUNT(*) FROM (SELECT domain_code,business_code,revision FROM mdm_publication GROUP BY domain_code,business_code,revision HAVING COUNT(*)>1) dup","重复发布事件");
            check(db,"SELECT COUNT(*) FROM mdm_publication p LEFT JOIN mdm_master m ON m.domain_code=p.domain_code AND m.business_code=p.business_code LEFT JOIN mdm_revision r ON r.master_id=m.id AND r.revision=p.revision WHERE r.master_id IS NULL","存在无对应版本的发布事件");
            return new Report(from,"19",count(db,"mdm_master"),count(db,"mdm_revision"),count(db,"mdm_publication"),verifyIndex(db));
        }
    }
    private static long count(JdbcTemplate db,String table){return db.queryForObject("SELECT COUNT(*) FROM "+table,Long.class);}
    private static void check(JdbcTemplate db,String sql,String error){
        if(db.queryForObject(sql,Long.class)!=0L){throw new IllegalStateException(error);}
    }
    /** 长度编码保留 NULL、空串和边界；只将摘要留在内存，不输出业务字段、会话或口令。 */
    private static byte[] fingerprint(Connection conn,boolean views) throws Exception {
        var digest=MessageDigest.getInstance("SHA-256");
        try(var data=new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(),digest));var statement=conn.createStatement()){
            var ledgers=new java.util.ArrayList<>(LEDGERS);
            if(views){ledgers.add("mdm_catalog_view ORDER BY id");}
            for(String ledger:ledgers){
                data.writeUTF(ledger);
                try(var rs=statement.executeQuery("SELECT * FROM "+ledger)){
                    int cols=rs.getMetaData().getColumnCount();
                    while(rs.next()) {
                        data.writeInt(cols);
                        for(int i=1;i<=cols;i++){
                            String value=rs.getString(i);
                            if(value==null){data.writeInt(-1);continue;}
                            byte[] bytes=value.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                            data.writeInt(bytes.length);data.write(bytes);
                        }
                    }
                    data.writeInt(0);
                }
            }
        }
        return digest.digest();
    }
    private record Data(String id,String domain,String state,String json){ }
    private record Entry(String domain,String hash,BigDecimal number,Integer day){ }
    /** 分页从快照独立重算预期值，比较字段归属、哈希和两个范围列；不自动修正差异。 */
    static long verifyIndex(JdbcTemplate db) {
        var mapper=JsonMapper.builder().build();
        Map<String,List<Field>> models=new HashMap<>();
        db.query("SELECT code,schema_json FROM mdm_model",r->{models.put(r.getString(1),mapper.readValue(r.getString(2),new TypeReference<List<Field>>(){}));});
        String after="";long total=0;
        while(true){
            var rows=db.query("SELECT id,domain_code,lifecycle,payload_json FROM mdm_master WHERE id>? ORDER BY id LIMIT 128",
                    (r,n)->new Data(r.getString(1),r.getString(2),r.getString(3),r.getString(4)),after);
            if(rows.isEmpty()){break;}
            String end=rows.getLast().id();
            var entries=new HashMap<List<String>,Entry>();
            var refs=new HashMap<List<String>,List<String>>();
            var unique=new HashMap<List<String>,List<String>>();
            db.query("SELECT k.master_id,k.field_code,t.domain_code,t.business_code,t.lifecycle FROM mdm_reference k JOIN mdm_master t ON t.id=k.target_id WHERE k.master_id>? AND k.master_id<=?",
                    r->{refs.put(List.of(r.getString(1),r.getString(2)),List.of(r.getString(3),r.getString(4),r.getString(5)));},after,end);
            db.query("SELECT master_id,field_code,domain_code,value_hash FROM mdm_unique_value WHERE master_id>? AND master_id<=?",
                    r->{unique.put(List.of(r.getString(1),r.getString(2)),List.of(r.getString(3),r.getString(4)));},after,end);
            db.query("SELECT master_id,field_code,domain_code,exact_hash,numeric_value,calendar_day FROM mdm_field_index WHERE master_id>? AND master_id<=?",
                    r->{BigDecimal num=r.getBigDecimal(5);entries.put(List.of(r.getString(1),r.getString(2)),new Entry(r.getString(3),r.getString(4),num==null?null:num.stripTrailingZeros(),r.getObject(6,Integer.class)));},after,end);
            for(var row:rows) {
                var values=mapper.readValue(row.json(),new TypeReference<Map<String,String>>(){});
                if("ACTIVE".equals(row.state())) {
                    for(Field f:models.get(row.domain())) {
                        String value=values.get(f.code());
                        if(value==null||value.isBlank()){continue;}
                        var key=List.of(row.id(),f.code());
                        if(f.type()==MdmTypes.FieldType.REFERENCE && !List.of(f.referenceDomain(),value,"ACTIVE").equals(refs.remove(key))){
                            throw new IllegalStateException("生效档案的跨域引用索引不一致");
                        }
                        if(Boolean.TRUE.equals(f.unique()) && !List.of(row.domain(),MdmStore.digest(MdmStore.normalized(value))).equals(unique.remove(key))){
                            throw new IllegalStateException("生效档案的唯一值索引不一致");
                        }
                    }
                }
                for(Object[] expected:SearchIndexV1.rows(row.id(),row.domain(),models.get(row.domain()),values)){
                    var num=(BigDecimal)expected[4];
                    var entry=new Entry(row.domain(),(String)expected[3],num==null?null:num.stripTrailingZeros(),(Integer)expected[5]);
                    if(!entry.equals(entries.remove(List.of(row.id(),(String)expected[2])))){throw new IllegalStateException("档案缺少正确的已发布属性索引");}
                    total++;
                }
            }
            if(!entries.isEmpty()||!refs.isEmpty()||!unique.isEmpty()){throw new IllegalStateException("存在多余的属性、唯一值或引用索引");}
            after=end;
        }
        return total;
    }
}
