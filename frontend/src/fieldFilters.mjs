// 上海如静知华信息科技有限公司 · 目录与完整性结果共用已发布模型。
export const filterOps={EQ:'等于',GTE:'大于等于',LTE:'小于等于',BETWEEN:'介于（含边界）',EMPTY:'缺值',PRESENT:'有值'};
export const operators=type=>['EQ',...(['DECIMAL','DATE'].includes(type)?['GTE','LTE','BETWEEN']:[]),'EMPTY','PRESENT'];
export const needsValue=op=>!['EMPTY','PRESENT'].includes(op);
export function filterError(rows,fields) {
  if(rows.length>5||new Set(rows.map(r=>r.field)).size!==rows.length)return '同一属性不能重复，最多五项';
  for(const r of rows){
    const f=fields.find(it=>it.code===r.field);
    if(!f||!operators(f.type).includes(r.op))return '请选择有效的属性和比较方式';
    if(needsValue(r.op)&&(!r.value?.trim()||(r.op==='BETWEEN'&&!r.upper?.trim())))return '请填写完整的比较值';
  }
  return '';
}
