// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import React,{useState} from 'react';
import {Button,Dialog,Input} from '@alifd/next';
import {Failure,Pick} from './client.jsx';
import {filterOps,operators,needsValue,filterError} from './fieldFilters.mjs';

/** 仅「应用」替换已提交的查询；取消编辑保留原结果。 */
export function FieldFilters({fields,applied,onApply,onClose}) {
  const fresh=field=>({field,op:'EQ',value:'',upper:''});
  const [rows,set]=useState(()=>applied.length?applied:[fresh(fields[0].code)]),[error,fail]=useState('');
  const next=fields.find(f=>!rows.some(r=>r.field===f.code));
  function edit(i,node){set(rows.map((r,j)=>j===i?node:r));fail('');}
  function apply(){const msg=filterError(rows,fields);fail(msg);if(!msg)onApply(rows);}
  return <Dialog visible title="属性筛选" onClose={onClose} style={{width:780,maxWidth:'96vw'}} footer={<>
    <Button onClick={onClose}>取消</Button> <Button type="primary" onClick={apply}>应用筛选</Button></>}>
    <Failure error={error}/>
    {rows.map((r,i)=>{
      const f=fields.find(f=>f.code===r.field), opts=fields.filter(f=>f.code===r.field||!rows.some(other=>other.field===f.code));
      const input=(key,label)=>f.type==='CHOICE'?<Pick label={label} value={r[key]} options={f.choices||[]} onChange={v=>edit(i,{...r,[key]:v})}/>:
        <Input aria-label={label} placeholder={f.type==='DATE'?'YYYY-MM-DD':label} value={r[key]||''} maxLength={200} onChange={v=>edit(i,{...r,[key]:v})}/>;
      return <div className="filters field-filter-row" key={i}>
        <Pick label={'属性 '+(i+1)} value={r.field} options={opts.map(f=>({value:f.code,label:f.title}))} onChange={v=>edit(i,fresh(v))}/>
        <Pick label={'比较方式 '+(i+1)} value={r.op} options={operators(f.type).map(op=>({value:op,label:filterOps[op]}))}
          onChange={op=>edit(i,{field:r.field,op,value:'',upper:''})}/>
        {needsValue(r.op)&&input('value',r.op==='BETWEEN'?'起始值':'比较值')}{r.op==='BETWEEN'&&input('upper','结束值')}
        <Button text type="primary" onClick={()=>{set(rows.filter((_,j)=>i!==j));fail('');}}>移除</Button>
      </div>;
    })}
    {next&&rows.length<5&&<Button onClick={()=>set([...rows,fresh(next.code)])}>添加条件</Button>}
  </Dialog>;
}
