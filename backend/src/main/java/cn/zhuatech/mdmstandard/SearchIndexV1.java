package cn.zhuatech.mdmstandard;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import static cn.zhuatech.mdmstandard.MdmTypes.*;

/** 上海如静知华信息科技有限公司 · 旧库回填与新发布使用同一索引编码；若变更编码应发布新版本并迁移。 */
public final class SearchIndexV1 {
    public static final String INSERT="INSERT INTO mdm_field_index(master_id,domain_code,field_code,exact_hash,numeric_value,calendar_day) VALUES(?,?,?,?,?,?)";
    private SearchIndexV1() { }
    static String hash(FieldType type,String canonical) {
        return MdmStore.digest(type==FieldType.TEXT?MdmStore.normalized(canonical):canonical);
    }
    public static List<Object[]> rows(String id,String domain,List<Field> fields,Map<String,String> payload) {
        List<Object[]> rows=new ArrayList<>();
        for(var f:fields) {
            String v=payload.get(f.code());
            if(v!=null&&!v.isBlank()) {
                BigDecimal number=f.type()==FieldType.DECIMAL?new BigDecimal(v):null;
                Integer day=f.type()==FieldType.DATE?Math.toIntExact(LocalDate.parse(v).toEpochDay()):null;
                rows.add(new Object[]{id,domain,f.code(),hash(f.type(),number==null?v:number.stripTrailingZeros().toPlainString()),number,day});
            }
        }
        return rows;
    }
}
