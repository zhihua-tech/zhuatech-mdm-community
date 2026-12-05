// 上海如静知华信息科技有限公司 · https://www.zhuatech.cn/
const all=['ADMIN','STEWARD','REVIEWER','READER'],writers=['ADMIN','STEWARD'],review=['ADMIN','REVIEWER'],admin=['ADMIN'];
const groups=[
  ['我的工作',[['prepare','待我提交',writers],['review','待我审核',review]]],
  ['主数据档案',[['masters','主数据目录',all],['lookup','来源编码反查',all]]],
  ['数据治理',[['changes','变更申请',['ADMIN','STEWARD','REVIEWER']],['quality','数据质量检查',['ADMIN','STEWARD','REVIEWER']],['duplicates','重复候选',all],['models','数据模型',all]]],
  ['接入与分发',[['imports','数据导入',writers],['batches','导入批次',writers],['feed','发布记录',admin,'CHANGE_FEED']]],
  ['平台管理',[['accounts','用户与权限',admin],['audit','操作审计',admin],['addons','扩展授权',admin]]],
];
export function navigation(role,addons={}){
  return groups.map(([group,items])=>({group,items:items.filter(([, ,roles,gate])=>roles.includes(role)&&(!gate||addons[gate]))
    .map(([id,title])=>({id,title,group,scoped:group!=='平台管理'}))})).filter(g=>g.items.length);
}
export function resolvePage(groups,page,role){
  return groups.flatMap(g=>g.items).find(item=>item.id===(page||(role==='REVIEWER'?'review':'masters')));
}
export const lists={changes:'ALL',prepare:'PREPARE',review:'REVIEW'};
