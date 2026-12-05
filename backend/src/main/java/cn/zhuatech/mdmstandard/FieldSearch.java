package cn.zhuatech.mdmstandard;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import static cn.zhuatech.mdmstandard.MdmException.require;
import static cn.zhuatech.mdmstandard.MdmTypes.*;

/** 上海如静知华信息科技有限公司 · 只使用发布模型和预定义运算生成条件，字段和值不拼入 SQL。 */
public final class FieldSearch {
    private FieldSearch() { }
    public record Condition(String field,String op,String value,String upper) { }
    public record Request(String domain,String status,String q,Integer page,List<Condition> filters) { }

    static String predicate(Model model,List<Condition> filters,List<Object> args) {
        require(filters!=null && filters.size()<=5,"属性筛选最多五项");
        var sql=new StringBuilder();
        var seen=new HashSet<String>();
        for(var c:filters) {
            require(c!=null && c.field()!=null && c.op()!=null,"筛选条件不完整");
            Field f=model.fields().stream().filter(it->it.code().equals(c.field())).findFirst().orElse(null);
            require(f!=null && seen.add(c.field()),"筛选字段不在已发布模型内，或字段重复");
            boolean empty="EMPTY".equals(c.op()), present="PRESENT".equals(c.op());
            sql.append(empty?" AND id NOT IN (":" AND id IN (");
            sql.append("SELECT master_id FROM mdm_field_index WHERE domain_code=? AND field_code=?");
            args.add(model.code()); args.add(f.code());
            if(empty||present) {
                require(blank(c.value())&&blank(c.upper()),"有值或缺值筛选不接受比较值");
            } else if("EQ".equals(c.op())) {
                require(blank(c.upper()),"等于条件只接受一个值");
                sql.append(" AND exact_hash=?"); args.add(SearchIndexV1.hash(f.type(),value(f,c.value())));
            } else {
                boolean between="BETWEEN".equals(c.op());
                require(between||"GTE".equals(c.op())||"LTE".equals(c.op()),"不支持的比较方式");
                require(f.type()==FieldType.DECIMAL||f.type()==FieldType.DATE,"仅数值或日期支持范围筛选");
                sql.append(f.type()==FieldType.DECIMAL?" AND numeric_value":" AND calendar_day");
                sql.append(between?" BETWEEN ? AND ?":"GTE".equals(c.op())?" >= ?":" <= ?");
                BigDecimal lower=ordered(f,c.value());
                args.add(f.type()==FieldType.DATE?(Object)lower.intValueExact():lower);
                if(between) {
                    BigDecimal upper=ordered(f,c.upper());
                    require(lower.compareTo(upper)<=0,"起始值不能大于结束值");
                    args.add(f.type()==FieldType.DATE?(Object)upper.intValueExact():upper);
                } else { require(blank(c.upper()),"单边范围不接受第二个值"); }
            }
            sql.append(')');
        }
        return sql.toString();
    }
    private static boolean blank(String s) { return s==null||s.isBlank(); }
    private static String value(Field f,String raw) {
        require(!blank(raw)&&raw.length()<=200 && raw.chars().noneMatch(Character::isISOControl),"筛选值不可为空、过长或包含控制字符");
        try {
            return ModelService.canonical(f,raw.strip());
        } catch(IllegalArgumentException|DateTimeException e) {
            throw new MdmException(org.springframework.http.HttpStatus.BAD_REQUEST,f.title()+"筛选值格式无效");
        }
    }
    private static BigDecimal ordered(Field f,String raw) {
        String canonical=value(f,raw);
        return f.type()==FieldType.DATE?BigDecimal.valueOf(LocalDate.parse(canonical).toEpochDay()):new BigDecimal(canonical);
    }
}
