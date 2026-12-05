package cn.zhuatech.mdmstandard;

import java.util.List;
import org.springframework.web.bind.annotation.*;
import static cn.zhuatech.mdmstandard.MdmTypes.Actor;

/** 复用统一会话认证，从服务端注入当前账号；不接受指定所有者参数。 */
@RestController
@RequestMapping("/api/catalog-views/{domain}")
public class CatalogViewController {
    private final CatalogViews views;
    public CatalogViewController(CatalogViews views){this.views=views;}
    @GetMapping
    public List<CatalogViews.View> list(@RequestAttribute(name="cn.zhuatech.mdmstandard.MdmTypes$Actor") Actor actor,@PathVariable String domain){
        return views.list(actor,domain);
    }
    @PostMapping
    public CatalogViews.View save(@RequestAttribute(name="cn.zhuatech.mdmstandard.MdmTypes$Actor") Actor actor,@PathVariable String domain,@RequestBody CatalogViews.Input input){
        return views.save(actor,domain,input);
    }
    @DeleteMapping("/{id}")
    public void remove(@RequestAttribute(name="cn.zhuatech.mdmstandard.MdmTypes$Actor") Actor actor,@PathVariable String domain,@PathVariable String id){
        views.remove(actor,domain,id);
    }
}
