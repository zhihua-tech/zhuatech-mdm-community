// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import React,{useState} from 'react';
import {Dialog,Input,Table} from '@alifd/next';
import {api,Failure,Grid,useQuery} from './client.jsx';

export function RecoveryValues({model,kept,restored,left,right}){
  return <Grid compact items={[{code:'NAME',title:'名称'},...model.fields]} primaryKey="code">
    <Table.Column title="恢复字段" dataIndex="title"/>
    <Table.Column title={kept} cell={(_,i,r)=>left[r.code]||'—'}/>
    <Table.Column title={restored} cell={(_,i,r)=>right[r.code]||'—'}/>
  </Grid>;
}

export function UnmergeRequest({path,model,onClose,onSaved}){
  const report=useQuery(path,0),p=report.data;
  const [reason,note]=useState(''),[busy,wait]=useState(false),[error,fail]=useState('');
  async function save(){
    if(!p||busy||!reason.trim())return;
    wait(true);fail('');
    try{const row=await api(path,{method:'POST',body:{originalChange:p.originalChange,reason}});onSaved(row.id);}
    catch(e){fail(e.message);}finally{wait(false);}
  }
  return <Dialog visible title="申请撤销合并" className="editor" onCancel={()=>!busy&&onClose()} onClose={()=>!busy&&onClose()}
    okProps={{children:'生成撤销申请',disabled:!p||!reason.trim()||busy,loading:busy}} onOk={save}>
    <Failure error={report.error||error}/>{report.loading && <p>正在核对合并凭据…</p>}
    {p && <><p>原合并单：{p.originalChange}</p>
      <p>恢复 {p.restored} 为独立档案；将 {p.movedKeys} 条外部编码从 {p.kept} 归还给 {p.restored}。</p>
      <RecoveryValues model={model} kept={p.kept} restored={p.restored} left={p.keptValues} right={p.restoredValues}/>
      <label>撤销原因 *<Input.TextArea value={reason} maxLength={500} onChange={note}/></label></>}
  </Dialog>;
}
