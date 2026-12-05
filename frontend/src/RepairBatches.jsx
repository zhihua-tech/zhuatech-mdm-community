// 上海如静知华信息科技有限公司 · https://www.zhuatech.cn/
import React,{useRef,useState} from 'react';
import {Button,Dialog,Input,Table} from '@alifd/next';
import {api,date,Failure,Grid,Pager,Pick,Status,useQuery} from './client.jsx';

export function RepairValue({field,label,value,onChange,disabled}){
  return field.type==='CHOICE'?<Pick label={label} options={field.choices} value={value} onChange={onChange} disabled={disabled}/>:
    <Input aria-label={label} value={value} onChange={onChange} disabled={disabled} maxLength={200}
      placeholder={field.type==='REFERENCE'?field.referenceDomain+' 档案编码':field.type==='DATE'?'YYYY-MM-DD':undefined}/>;
}

export function BatchEditor({rows,path,field,modelVersion,onClose,onCreated}){
  const [values,edit]=useState({}),[shared,fill]=useState(''),[reason,note]=useState('');
  const [checked,verify]=useState(null),[error,fail]=useState(''),[busy,wait]=useState(false);
  const pending=useRef(false),key=useRef(null);
  function reset(){verify(null);fail('');key.current=null;}
  function change(code,v){reset();edit(prev=>({...prev,[code]:v}));}
  async function submit(create){
    if(pending.current||create&&!checked?.ready)return;
    pending.current=true;wait(true);fail('');key.current??=crypto.randomUUID();
    const body={modelVersion,reason,requestKey:key.current,rows:rows.map(r=>({code:r.code,revision:r.currentRevision,value:values[r.code]}))};
    try {
      const res=await api(path+'/batches'+(create?'':'/preview'),{method:'POST',body});
      if(create)onCreated(res.batch.id);else verify(res);
    }catch(e){fail(e.message);}finally{pending.current=false;wait(false);}
  }
  return <Dialog visible title={'批量补录 · '+field.title} className="editor" style={{width:900}} footer={false} onClose={()=>{if(!busy)onClose();}}>
    <Failure error={error}/>
    {!field.unique&&<div className="filters"><RepairValue field={field} label="统一补录值" value={shared} onChange={fill} disabled={busy}/>
      <Button disabled={busy||!shared.trim()} onClick={()=>{reset();edit(Object.fromEntries(rows.map(r=>[r.code,shared])));}}>填入全部选中行</Button></div>}
    <Grid compact items={rows} primaryKey="code">
      <Table.Column title="档案编码" dataIndex="code"/><Table.Column title="检查时名称" dataIndex="name"/>
      <Table.Column title="基础版本" dataIndex="currentRevision" width={84}/>
      <Table.Column title={'拟补录 · '+field.title} cell={(_,i,r)=><RepairValue label={'补录值 '+r.code} field={field}
        value={values[r.code]||''} onChange={v=>change(r.code,v)} disabled={busy}/>}/>
      <Table.Column title="预检结果" cell={(_,i,r)=>{const x=checked?.rows.find(v=>v.code===r.code);
        return x?x.issues.length?x.issues.map(v=>v.message).join('；'):'通过 · '+x.value:'—';}}/>
    </Grid><label className="form-grid">修订原因 *
      <Input.TextArea aria-label="批量修订原因" value={reason} maxLength={500} disabled={busy} onChange={v=>{reset();note(v);}}/></label>
    <div className="footer-actions"><span>{rows.length} 条档案 · 分别审核</span>
      <Button disabled={busy||!reason.trim()||rows.some(r=>!values[r.code]?.trim())} onClick={()=>submit(false)}>预检明细</Button>
      <Button type="primary" loading={busy} disabled={busy||!checked?.ready} onClick={()=>submit(true)}>创建补录单</Button></div>
  </Dialog>;
}

export function BatchHistory({path,onOpen,onClose}){
  const [page,turn]=useState(1),q=useQuery(path+'/batches?page='+page,0);
  return <Dialog visible title="补录批次" className="editor" style={{width:800}} footer={false} onClose={onClose}>
    <Failure error={q.error}/><Grid compact items={q.data?.items} loading={q.loading}>
      <Table.Column title="创建时间" dataIndex="createdAt" cell={date}/><Table.Column title="经办人" dataIndex="owner"/>
      <Table.Column title="修订原因" dataIndex="reason"/><Table.Column title="单据进度" cell={(_,i,r)=>'已发布 '+r.published+' / '+r.size+'，撤销 '+r.cancelled}/>
      <Table.Column title="操作" cell={(_,i,r)=><Button text type="primary" onClick={()=>onOpen(r.id)}>查看明细</Button>}/>
    </Grid><Pager data={q.data} onPage={turn}/></Dialog>;
}
export function BatchDetail({path,id,onChange,onClose}){
  const q=useQuery(path+'/batches/'+encodeURIComponent(id),0),b=q.data?.batch;
  return <Dialog visible title="批量补录明细" className="editor" style={{width:780}} footer={false} onClose={onClose}>
    <Failure error={q.error}/>{b&&<p>{b.owner} · 模型 V{b.modelVersion} · {b.reason}　已发布 {b.published} / {b.size}，撤销 {b.cancelled}</p>}
    <Grid compact items={q.data?.items} loading={q.loading} primaryKey="code"><Table.Column title="档案编码" dataIndex="code"/>
      <Table.Column title="基础版本" dataIndex="base_revision"/><Table.Column title="状态" dataIndex="status" cell={v=><Status value={v}/>}/>
      <Table.Column title="操作" cell={(_,i,r)=><Button text type="primary" onClick={()=>onChange(r.change_id)}>查看修订单</Button>}/>
    </Grid></Dialog>;
}
