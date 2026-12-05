package cn.zhuatech.mdmstandard;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import static cn.zhuatech.mdmstandard.MdmTypes.*;

/** 上海如静知华信息科技有限公司 · 只比较两个明确指定的模型定义，不解读业务数据。 */
final class ModelDiff {
    private ModelDiff() { }
    record Delta(String field,String property,List<String> before,List<String> after) { }
    record Stamp(Integer version,String publisher,Long publishedAt,String reason) { }
    record Comparison(String domain,Stamp from,Stamp to,List<Delta> differences) { }

    static List<Delta> compare(Model left,Model right) {
        List<Delta> rows=new ArrayList<>();
        add(rows,null,"DOMAIN_TITLE",value(left.title()),value(right.title()));
        add(rows,null,"NAME_RULE",value(left.nameRule().name()),value(right.nameRule().name()));
        var a=index(left);
        var b=index(right);
        // 插入新字段不会被误报为后续所有旧字段都发生了移位。
        var commonLeft=a.keySet().stream().filter(b::containsKey).toList();
        var commonRight=b.keySet().stream().filter(a::containsKey).toList();
        if(!commonLeft.equals(commonRight)) {
            add(rows,null,"FIELD_ORDER",List.copyOf(a.keySet()),List.copyOf(b.keySet()));
        }
        var codes=new LinkedHashSet<>(a.keySet());
        codes.addAll(b.keySet());
        for(String code:codes) {
            Field old=a.get(code),next=b.get(code);
            var before=properties(old);
            var after=properties(next);
            for(String property:before.keySet()) {
                add(rows,code,property,before.get(property),after.get(property));
            }
            if(old==null || next==null) {
                add(rows,code,"POSITION",old==null?List.of():value(Integer.toString(left.fields().indexOf(old)+1)),
                        next==null?List.of():value(Integer.toString(right.fields().indexOf(next)+1)));
            }
        }
        return List.copyOf(rows);
    }
    private static Map<String,Field> index(Model m) {
        var result=new LinkedHashMap<String,Field>();
        m.fields().forEach(f->result.put(f.code(),f));
        return result;
    }
    private static Map<String,List<String>> properties(Field f) {
        var result=new LinkedHashMap<String,List<String>>();
        result.put("TITLE",f==null?List.of():value(f.title()));
        result.put("TYPE",f==null?List.of():value(f.type().name()));
        result.put("REQUIRED",f==null?List.of():value(Boolean.toString(Boolean.TRUE.equals(f.required()))));
        result.put("UNIQUE",f==null?List.of():value(Boolean.toString(Boolean.TRUE.equals(f.unique()))));
        result.put("REFERENCE",f==null?List.of():value(f.referenceDomain()));
        result.put("MINIMUM",f==null?List.of():value(f.minimum()));
        result.put("MAXIMUM",f==null?List.of():value(f.maximum()));
        result.put("CHOICES",f==null||f.choices()==null?List.of():f.choices());
        List<String> ranks=new ArrayList<>();
        if(f!=null && f.authoritySource()!=null) {
            ranks.add(f.authoritySource());
            if(f.fallbackSources()!=null) {
                ranks.addAll(f.fallbackSources());
            }
        }
        result.put("SOURCE_ORDER",ranks);
        return result;
    }
    private static List<String> value(String v) {
        return v==null?List.of():List.of(v);
    }
    private static void add(List<Delta> rows,String field,String property,List<String> before,List<String> after) {
        if(!before.equals(after)) {
            rows.add(new Delta(field,property,List.copyOf(before),List.copyOf(after)));
        }
    }
}
