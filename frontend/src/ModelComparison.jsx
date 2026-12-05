// 上海如静知华信息科技有限公司 · https://www.zhuatech.cn/
import React,{useState} from 'react';
import {Button,Dialog,NumberPicker,Table} from '@alifd/next';
import {date,Failure,Grid,Pick,types,useQuery} from './client.jsx';

const names={DOMAIN_TITLE:'域名称',NAME_RULE:'重复候选规则',FIELD_ORDER:'字段顺序',POSITION:'字段位置',TITLE:'字段名称',
  TYPE:'字段类型',REQUIRED:'是否必填',UNIQUE:'是否唯一',REFERENCE:'引用域',MINIMUM:'数值下限',MAXIMUM:'数值上限',CHOICES:'字典选项',SOURCE_ORDER:'来源优先顺序'};
function display(property,values){
  if(!values?.length)return '—';
  if(property==='TYPE')return types[values[0]]||values[0];
  if(property==='REQUIRED'||property==='UNIQUE')return values[0]==='true'?'是':'否';
  if(property==='NAME_RULE')return ({EXACT:'规范化名称一致',CN_COMPANY:'中文企业名称主体一致'})[values[0]]||values[0];
  return values.join(property==='SOURCE_ORDER'||property==='FIELD_ORDER'?' → ':'、');
}
function history(stamp){return [stamp.publisher,stamp.publishedAt?date(stamp.publishedAt):'',stamp.reason].filter(Boolean).join(' · ');}
export function DifferenceGrid({rows,loading,left,right,empty='所选定义间没有差异'}){
  return <Grid compact loading={loading} items={rows} primaryKey={r=>(r.field?'F:'+r.field:'M')+':'+r.property} empty={empty}>
    <Table.Column title="字段编码" dataIndex="field" cell={v=>v||'域级设置'}/>
    <Table.Column title="变更项" dataIndex="property" cell={v=>names[v]||v}/>
    <Table.Column title={left} cell={(_,i,r)=><span className="cell-wrap">{display(r.property,r.before)}</span>}/>
    <Table.Column title={right} cell={(_,i,r)=><span className="cell-wrap">{display(r.property,r.after)}</span>}/>
  </Grid>;
}
export function ModelComparison({model,draft,initialFrom,initialTo,onPair,onClose}){
  const [from,base]=useState(initialFrom),[to,target]=useState(initialTo),[filter,select]=useState(''),[retry,bump]=useState(0);
  const valid=Number.isInteger(from)&&Number.isInteger(to)&&from>0&&from<to&&to<=model.version;
  const suffix=draft?'draft/compare?token='+encodeURIComponent(draft.token):valid?'versions/compare?'+new URLSearchParams({from,to}):null;
  const result=useQuery(suffix?'/models/'+encodeURIComponent(model.code)+'/'+suffix:null,retry),data=result.data;
  const fields=[...new Set((data?.differences||[]).map(r=>r.field).filter(Boolean))];
  const rows=(data?.differences||[]).filter(r=>!filter||r.field===filter);
  const left=data?'V'+data.from.version:'基准',right=draft?'未发布草稿':data?'V'+data.to.version:'对比';
  function pair(a,b){
    base(a);target(b);select('');
    if(Number.isInteger(a)&&Number.isInteger(b)&&a>0&&a<b&&b<=model.version)onPair(a,b);
  }
  return <Dialog visible className="editor" style={{width:850}} title={(draft?'草稿变更明细':'模型版本对比')+' · '+model.code} footer={false} onClose={onClose}>
    <div className="filters">{!draft&&<>
      <label>基准版本 <NumberPicker aria-label="基准模型版本" min={1} max={model.version-1} precision={0} value={from} onChange={v=>pair(v,to)}/></label>
      <label>对比版本 <NumberPicker aria-label="对比模型版本" min={2} max={model.version} precision={0} value={to} onChange={v=>pair(from,v)}/></label></>}
      {fields.length>0&&<Pick label="筛选变更字段" value={filter} options={[{value:'',label:'全部变更'},...fields]} onChange={select}/>}</div>
    {!draft&&!valid&&<Failure error="请选择两个已发布版本，基准版本须早于对比版本。"/>}
    <Failure error={result.error}/>{result.error&&<Button onClick={()=>bump(v=>v+1)}>重新读取</Button>}
    {data&&<><p>{left}：{history(data.from)}</p><p>{right}：{history(data.to)}</p></>}
    {(draft||valid)&&!result.error&&<DifferenceGrid loading={result.loading} rows={rows} left={left} right={right}/>}
  </Dialog>;
}
