// 上海如静知华信息科技有限公司 · https://www.zhuatech.cn/
import React,{useState} from 'react';
import {Button,Dialog,Input,Table} from '@alifd/next';
import {api,date,Failure,Grid,Pager,Pick,useQuery} from './client.jsx';

export function ChoiceMappings({model,source,actor,onClose,onUpdate}){
  const path='/choice-mappings/'+encodeURIComponent(model.code)+'/'+encodeURIComponent(source);
  const [tick,bump]=useState(0),[history,setHistory]=useState(false),[page,turn]=useState(1),[form,edit]=useState(null);
  const list=useQuery(path,tick),past=useQuery(history?path+'/history?page='+page:null,tick);
  const write=actor.role==='ADMIN',fields=model.fields.filter(f=>f.type==='CHOICE');
  const items=history?past.data?.items:list.data?.rules.slice((page-1)*25,page*25);
  const current=list.data?.version;
  return <Dialog visible title={'来源字典 · '+source+' / '+model.title} className="editor" style={{width:860}} footer={false} onClose={onClose}>
    <Failure error={list.error||past.error}/><div className="filters">
      <Button onClick={()=>{setHistory(!history);turn(1);}}>{history?'现行映射':'版本记录'}</Button>
      {!history&&write&&<Button type="primary" disabled={!fields.length||!list.data} onClick={()=>edit({field:fields[0].code,external:'',canonical:'',enabled:true,version:current})}>新增映射</Button>}
      <span>字典版本 {current!=null?'V'+current:'—'}</span></div>
    <Grid compact items={items} loading={list.loading||history&&past.loading} primaryKey="version" empty="暂无来源字典映射">
      <Table.Column title="字段" dataIndex="field"/><Table.Column title="外部码" dataIndex="external"/>
      <Table.Column title="标准值" dataIndex="canonical"/><Table.Column title="状态" dataIndex="enabled" cell={v=>v?'生效':'停用'}/>
      <Table.Column title="版本" dataIndex="version"/>{history?<Table.Column title="变更记录" cell={(_,i,r)=><span>{r.owner} · {date(r.at)} · {r.reason}</span>}/>:
        write&&<Table.Column title="操作" cell={(_,i,r)=><div className="actions"><Button text type="primary" onClick={()=>edit({...r,enabled:true,version:current,existing:true})}>{r.enabled?'调整':'启用'}</Button>
          {r.enabled&&<Button text onClick={()=>edit({...r,enabled:false,version:current,existing:true})}>停用</Button>}</div>}/>}
    </Grid><Pager data={history?past.data:{total:list.data?.rules.length||0,page,size:25}} onPage={turn}/>
    {form&&<MappingForm initial={form} fields={fields} onClose={()=>edit(null)} onSave={async data=>{
      await api(path,{method:'PUT',body:{...data,version:form.version,modelVersion:model.version}});
      edit(null);turn(1);bump(v=>v+1);onUpdate();
    }} onStale={()=>{edit(null);bump(v=>v+1);}}/>}
  </Dialog>;
}
function MappingForm({initial,fields,onSave,onClose,onStale}){
  const [field,setField]=useState(initial.field),[external,setExternal]=useState(initial.external),[canonical,setTarget]=useState(initial.canonical);
  const [reason,setReason]=useState(''),[busy,wait]=useState(false),[error,fail]=useState('');
  const selected=fields.find(f=>f.code===field);
  async function save(){
    if(busy)return;
    wait(true);fail('');
    try{await onSave({field,external,canonical,enabled:initial.enabled,reason});}catch(e){fail(e.message);}finally{wait(false);}
  }
  return <Dialog visible title={initial.enabled?'维护字典映射':'停用字典映射'} className="editor" onOk={save}
    onClose={()=>!busy&&onClose()} onCancel={()=>!busy&&onClose()} okProps={{disabled:busy||!reason.trim()||!external.trim()||!canonical,loading:busy}}>
    <Failure error={error}/>{error&&<Button text type="primary" onClick={onStale}>返回并刷新</Button>}
    <div className="form-grid">
      <label>字典字段 *<Pick label="字典字段" value={field} disabled={busy||initial.existing}
        options={fields.map(f=>({value:f.code,label:f.title+' · '+f.code}))} onChange={v=>{setField(v);setTarget('');}}/></label>
      <label>外部码 *<Input aria-label="外部码" value={external} maxLength={64} onChange={setExternal} disabled={busy||initial.existing}/></label>
      <label>标准值 *<Pick label="标准值" value={canonical||undefined} options={selected?.choices||[]} onChange={setTarget} disabled={busy||!initial.enabled}/></label>
      <label>变更原因 *<Input.TextArea aria-label="变更原因" maxLength={500} disabled={busy} value={reason} onChange={setReason}/></label>
    </div></Dialog>;
}
