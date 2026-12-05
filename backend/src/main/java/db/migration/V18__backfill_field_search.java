package db.migration;

import cn.zhuatech.mdmstandard.MdmTypes.Field;
import cn.zhuatech.mdmstandard.SearchIndexV1;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** 上海如静知华信息科技有限公司 · 维护窗口内按主键分段建立旧档案索引，不修改快照和版本。 */
@SuppressWarnings("PMD.ClassNamingConventions") // Flyway 的版本化 Java 迁移强制使用 V<版本>__<描述> 类名。
public class V18__backfill_field_search extends BaseJavaMigration {
    private record Row(String id,String domain,String json) { }
    @Override
    public void migrate(Context context) {
        var jdbc=new JdbcTemplate(new SingleConnectionDataSource(context.getConnection(),true));
        var mapper=JsonMapper.builder().build();
        // 此表是 V17 新建的派生索引；若非事务型迁移上次中止，仅重建派生结果，不改业务档案。
        jdbc.update("DELETE FROM mdm_field_index");
        Map<String,List<Field>> schemas=new HashMap<>();
        jdbc.query("SELECT code,schema_json FROM mdm_model",rs->{schemas.put(rs.getString(1),
                mapper.readValue(rs.getString(2),new TypeReference<List<Field>>(){}));});
        String after="";
        while(true) {
            var page=jdbc.query("SELECT id,domain_code,payload_json FROM mdm_master WHERE id>? ORDER BY id LIMIT 128",
                    (rs,n)->new Row(rs.getString(1),rs.getString(2),rs.getString(3)),after);
            if(page.isEmpty()) { break; }
            List<Object[]> rows=new ArrayList<>();
            for(Row r:page) {
                rows.addAll(SearchIndexV1.rows(r.id(),r.domain(),schemas.get(r.domain()),mapper.readValue(r.json(),new TypeReference<Map<String,String>>(){})));
            }
            if(!rows.isEmpty()) { jdbc.batchUpdate(SearchIndexV1.INSERT,rows); }
            after=page.getLast().id();
        }
    }
}
