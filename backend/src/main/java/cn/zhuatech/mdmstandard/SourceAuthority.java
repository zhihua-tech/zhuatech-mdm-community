package cn.zhuatech.mdmstandard;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import static cn.zhuatech.mdmstandard.MdmException.require;
import static cn.zhuatech.mdmstandard.MdmStore.code;
import static cn.zhuatech.mdmstandard.MdmTypes.*;

/** 上海如静知华信息科技有限公司 · 按申请的模型版本采信来源，不从当前模型倒推历史。 */
final class SourceAuthority {
    private SourceAuthority() { }
    record Observation(String value,String batchKey,String externalCode) { }
    record Decision(String field,String title,String authority,boolean supplied,String incoming,String selected,String action,
                    List<String> priority,String winner,Map<String,Observation> candidates) { }
    record Result(Map<String,String> values,List<Decision> decisions) { }

    /** 规则只约束来源导入；未提交的受保护字段总是保留，显式清空仍须通过模型必填校验。 */
    static Result resolve(Model model,String source,Map<String,String> input,Map<String,String> base) {
        return resolve(model,source,input,base,List.of(),null,null);
    }

    static boolean ranked(Field f) {
        return f.fallbackSources()!=null && !f.fallbackSources().isEmpty();
    }

    /** 跳过只做身份关联的版本；不可越过合并或模型升版去寻找更早的候选。 */
    static List<Decision> previous(MdmStore db,Master master,Model model) {
        String json=db.first("""
                SELECT d.decisions_json FROM mdm_revision r JOIN mdm_change c ON c.id=r.change_id
                LEFT JOIN mdm_source_decision d ON d.change_id=c.id
                WHERE r.master_id=? AND c.model_version=? AND c.operation<>'LINK_SOURCE'
                ORDER BY r.revision DESC LIMIT 1
                """,(rs,n)->rs.getString(1),master.id(),model.version());
        return json==null?List.of():db.read(json,new tools.jackson.core.type.TypeReference<>(){});
    }

    /** 人工只改其他字段时延续证据；对确实被人工改过的字段，不推测是哪一来源报的值。 */
    static void carryUnchanged(MdmStore db,Change change,Master master,Model model) {
        if(change.operation()!=Operation.UPDATE || model.fields().stream().noneMatch(SourceAuthority::ranked)
                || db.count("SELECT COUNT(*) FROM mdm_source_item WHERE change_id=?",change.id())!=0) {
            return;
        }
        var retained=previous(db,master,model).stream().filter(d->d.priority().size()>1 &&
                java.util.Objects.equals(master.values().get(d.field()),change.values().get(d.field())))
                .map(d->new Decision(d.field(),d.title(),d.authority(),false,null,change.values().get(d.field()),
                        "CARRIED",d.priority(),d.winner(),d.candidates())).toList();
        if(!retained.isEmpty()) {
            db.jdbc.update("INSERT INTO mdm_source_decision(change_id,decisions_json) VALUES(?,?)",change.id(),db.json(retained));
        }
    }

    static Result resolve(Model model,String source,Map<String,String> input,Map<String,String> base,
                          List<Decision> previous,String batch,String external) {
        if (model.fields().stream().noneMatch(f->f.authoritySource()!=null)) {
            return new Result(input,List.of());
        }
        require(input!=null && input.size()<=21,"来源属性数量超限");
        Map<String,String> values=new TreeMap<>();
        for (var item:input.entrySet()) {
            String key=code(item.getKey(),40);
            require(!values.containsKey(key),"来源字段编码重复");
            String value=item.getValue()==null?"":item.getValue().strip();
            require(value.length()<=200 && value.chars().noneMatch(Character::isISOControl),"来源字段长度超限或包含控制字符");
            values.put(key,value);
        }
        List<Decision> decisions=new ArrayList<>();
        for (Field f:model.fields()) {
            if (f.authoritySource()==null) {
                continue;
            }
            boolean supplied=values.containsKey(f.code());
            String incoming=values.get(f.code());
            if (ranked(f)) {
                var prior=previous.stream().filter(d->d.field().equals(f.code())).findFirst().orElse(null);
                var decision=rank(f,source,supplied,incoming,base.get(f.code()),prior,batch,external);
                if(decision.selected()==null) {
                    values.remove(f.code());
                } else {
                    values.put(f.code(),decision.selected());
                }
                decisions.add(decision);
                continue;
            }
            boolean accept=supplied && source.equals(f.authoritySource());
            String selected=accept?incoming:base.get(f.code());
            if (selected==null) {
                values.remove(f.code());
            } else {
                values.put(f.code(),selected);
            }
            decisions.add(new Decision(f.code(),f.title(),f.authoritySource(),supplied,incoming,selected,
                    accept?"ACCEPT":supplied?"KEEP_NON_AUTHORITY":"KEEP_ABSENT",List.of(f.authoritySource()),null,Map.of()));
        }
        return new Result(values,List.copyOf(decisions));
    }

    /** 未上送不等于撤回；只继承同一档案/模型版本中已经审批发布的来源证据。 */
    private static Decision rank(Field f,String source,boolean supplied,String incoming,String base,
                                 Decision prior,String batch,String external) {
        List<String> order=new ArrayList<>(List.of(f.authoritySource()));
        order.addAll(f.fallbackSources());
        Map<String,Observation> observed=new TreeMap<>();
        if(prior!=null) {
            observed.putAll(prior.candidates());
        }
        if(supplied && order.contains(source)) {
            if(incoming.isEmpty()) {
                observed.remove(source);
            } else {
                observed.put(source,new Observation(incoming,batch,external));
            }
        }
        String winner=order.stream().filter(observed::containsKey).findFirst().orElse(null);
        boolean protect=base!=null && (prior==null || prior.winner()==null) && !(supplied && source.equals(f.authoritySource()));
        return new Decision(f.code(),f.title(),f.authoritySource(),supplied,incoming,
                protect?base:winner==null?null:observed.get(winner).value(),
                protect?"KEEP_BASELINE":winner==null?"NO_SOURCE_VALUE":winner.equals(f.authoritySource())?"PRIMARY":"FALLBACK",
                List.copyOf(order),protect?null:winner,Map.copyOf(observed));
    }
}
