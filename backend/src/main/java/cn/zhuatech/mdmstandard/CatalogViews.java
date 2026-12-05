package cn.zhuatech.mdmstandard;

import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import static cn.zhuatech.mdmstandard.MdmTypes.*;
import static cn.zhuatech.mdmstandard.MdmException.*;
import static cn.zhuatech.mdmstandard.MdmStore.*;
import static cn.zhuatech.mdmstandard.AccessService.*;

/** 上海如静知华信息科技有限公司 · 私人目录视图不扩大读权限，也不固化当时命中的档案。 */
@Service
public class CatalogViews {
    public record Criteria(String q,String status,List<FieldSearch.Condition> filters) { }
    public record Input(String title,int modelVersion,Criteria criteria) { }
    public record View(String id,String title,int modelVersion,long createdAt,Criteria criteria,boolean usable,String issue) { }
    private final MdmStore db;
    private final ModelService models;
    public CatalogViews(MdmStore db,ModelService models){this.db=db;this.models=models;}
    private static void validate(Model model,Criteria c) {
        require(c!=null && c.status()!=null && List.of("","ACTIVE","RETIRED","MERGED").contains(c.status()),"视图状态无效");
        require(c.q()!=null && c.q().length()<=200 && c.q().chars().noneMatch(Character::isISOControl),"视图关键词无效");
        FieldSearch.predicate(model,c.filters(),new ArrayList<>());
    }
    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public List<View> list(Actor a,String requested) {
        browserRole(a);String d=domain(a,requested);Model m=models.model(d);
        return db.jdbc.query("SELECT id,title,model_version,created_at,criteria_json FROM mdm_catalog_view WHERE username=? AND domain_code=? ORDER BY created_at DESC,id",
                (r,n)->{
                    var c=db.read(r.getString(5),new TypeReference<Criteria>(){});
                    String issue=null;
                    try{validate(m,c);}catch(MdmException ex){issue=ex.getMessage();}
                    return new View(r.getString(1),r.getString(2),r.getInt(3),r.getLong(4),c,issue==null,issue);
                },a.username(),d);
    }
    @Transactional
    public View save(Actor a,String requested,Input input) {
        browserRole(a);String d=domain(a,requested);
        // 与模型发布采用同一写入门禁，保存时的版本核对与写入不可分割；不在锁内执行目录查询。
        db.lockWrites();
        Model model=models.model(d);
        conflict(input.modelVersion()==model.version(),"模型已更新，请刷新后重新保存");
        String title=required(input.title(),60,"视图名称"),key=digest(normalized(title));
        validate(model,input.criteria());
        var c=input.criteria();
        var criteria=new Criteria(c.q().strip(),c.status(),c.filters().stream().map(f->new FieldSearch.Condition(
                f.field(),f.op(),compact(f.value()),compact(f.upper()))).toList());
        require(db.count("SELECT COUNT(*) FROM mdm_catalog_view WHERE username=? AND domain_code=?",a.username(),d)<12,"每个域最多保存十二个个人视图");
        conflict(db.count("SELECT COUNT(*) FROM mdm_catalog_view WHERE username=? AND domain_code=? AND title_key=?",a.username(),d,key)==0,"已有同名个人视图");
        String id=id();long time=now();
        db.jdbc.update("INSERT INTO mdm_catalog_view(id,username,domain_code,title,title_key,model_version,criteria_json,created_at) VALUES(?,?,?,?,?,?,?,?)",
                id,a.username(),d,title,key,model.version(),db.json(criteria),time);
        db.audit(a.username(),"VIEW_SAVE",id,d);
        return new View(id,title,model.version(),time,criteria,true,null);
    }
    private static String compact(String value){return value==null||value.isBlank()?null:value.strip();}
    @Transactional
    public void remove(Actor a,String requested,String id) {
        browserRole(a);String d=domain(a,requested);
        if(db.jdbc.update("DELETE FROM mdm_catalog_view WHERE username=? AND domain_code=? AND id=?",a.username(),d,id)==0){
            throw missing("个人视图不存在");
        }
        db.audit(a.username(),"VIEW_REMOVE",id,d);
    }
}
