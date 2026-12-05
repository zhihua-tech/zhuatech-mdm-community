// 上海如静知华信息科技有限公司 · https://www.zhuatech.cn/
import test from 'node:test';
import assert from 'node:assert/strict';
import {navigation,resolvePage,lists} from './navigation.mjs';
import {worklistOptions} from './worklist.mjs';
const enabled={CHANGE_FEED:true};
test('管理员五组十四项；数据质量属于基本治理，发布记录与授权配置分离',()=>{
  const nav=navigation('ADMIN',enabled),items=nav.flatMap(g=>g.items);
  assert.equal(nav.length,5);assert.equal(new Set(items.map(i=>i.id)).size,14);
  assert.equal(resolvePage(navigation('STEWARD'),'quality','STEWARD').group,'数据治理');
  assert.equal(resolvePage(navigation('READER'),'quality','READER'),undefined);
  assert.equal(resolvePage(nav,'feed','ADMIN').scoped,true);
  for(const id of ['audit','accounts','addons'])assert.equal(resolvePage(nav,id,'ADMIN').scoped,false);
  assert.equal(resolvePage(navigation('ADMIN'),'feed','ADMIN'),undefined);
});
test('角色、默认入口、可见工作清单一致，集成账号无菜单',()=>{
  for(const role of ['ADMIN','REVIEWER','STEWARD','READER']){
    const groups=navigation(role,enabled), pages=groups.flatMap(g=>g.items).map(i=>i.id);
    assert.equal(resolvePage(groups,'',role).id,role==='REVIEWER'?'review':'masters');
    if(role!=='READER')assert.deepEqual(new Set(pages.filter(id=>lists[id]).map(id=>lists[id])),new Set(worklistOptions(role).map(i=>i.value)));
    if(role!=='ADMIN')assert(!pages.includes('feed')&&!pages.includes('addons'));
    if(role==='READER')assert.deepEqual(pages,['masters','lookup','duplicates','models']);
  }
  for(const role of ['INGEST','CONSUMER'])assert.deepEqual(navigation(role,enabled),[]);
});
test('原有七个页面名仍可访问，未知和无权限地址不冒充其他页面',()=>{
  const nav=navigation('ADMIN',enabled);
  for(const id of ['masters','changes','imports','models','accounts','addons','audit'])assert.equal(resolvePage(nav,id,'ADMIN').id,id);
  assert.equal(resolvePage(nav,'missing','ADMIN'),undefined);
  assert.equal(resolvePage(navigation('STEWARD',enabled),'review','STEWARD'),undefined);
});
