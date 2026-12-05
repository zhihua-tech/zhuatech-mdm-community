// 上海如静知华信息科技有限公司 · https://www.zhuatech.cn/
/** 区分本申请改值、合并两方差异、申请后发生的外部改值。空值只在渲染时显示占位符。 */
export function proposalDiff(fields, data, stale, staleSource) {
  return Object.entries(fields).map(([id,title])=>{
    const base=data.base[id]??'', next=data.change.values[id]??'', source=data.mergeBase[id]??'';
    const current=data.current.values?.[id]??'', sourceNow=data.mergeCurrent?.values?.[id]??'';
    const changes=[];
    if(base!==next) changes.push(base===''?'新增':next===''?'清空':'修改');
    if(data.change.mergeCode && base!==source) changes.push('两方不同');
    if(stale && base!==current) changes.push('基准已变');
    if(staleSource && source!==sourceNow) changes.push('来源已变');
    return {id,title,base,next,source,current,sourceNow,changes:changes.join('、')};
  });
}
