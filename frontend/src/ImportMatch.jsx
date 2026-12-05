// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import React,{useState} from 'react';
import {Button,Dialog,Input,Message,Table} from '@alifd/next';
import {api,Failure,Grid,useQuery} from './client.jsx';

/** 原批次不变；单行来源关联复用预检、草稿及独立审批。 */
export function ImportMatch({model,source,originalKey,row,code,hit,onClose,onCreated}){
  const detail=useQuery('/masters/'+encodeURIComponent(model.code)+'/'+encodeURIComponent(code)+'?sourcePreview=false&versionPreview=false',0);
  const target=detail.data?.master;
  const [key,setKey]=useState(''),[ready,mark]=useState(false),[busy,wait]=useState(false),[error,fail]=useState('');
  const [mappingVersion,version]=useState(null);
  const labels=[{code:'NAME',title:'名称'},...model.fields];
  const canLink=hit?.consistent && target?.status==='ACTIVE' && target.revision===hit.revision;
  const value=(values,field)=>Object.hasOwn(values,field)?(values[field]||'（空值）'):'—';
  async function proceed(){
    if(busy || !canLink)return;
    wait(true);fail('');
    const body={source,domain:model.code,modelVersion:model.version,batchKey:key.trim(),linkExisting:true,
      rows:[{externalCode:row.externalCode,businessCode:code,values:row.values}]};
    try{
      if(!ready){
        const result=await api('/imports/preview',{method:'POST',body});
        if(!result.ready)throw Error(result.rows.flatMap(r=>r.issues.filter(i=>i.severity==='ERROR').map(i=>i.message)).join('；'));
        mark(true);version(result.mappingVersion);
      }else{
        const saved=await api('/imports',{method:'POST',body:{...body,mappingVersion}});
        onCreated(saved);
      }
    }catch(e){fail(e.message);mark(false);}
    finally{wait(false);}
  }
  return <Dialog visible className="editor" style={{width:800}} title={'候选档案核对 · '+code}
    onClose={busy?()=>{}:onClose} closeMode={busy?[]:['close','esc','mask']} footer={false}>
    <Failure error={detail.error||error}/>
    <p>来源：{source} / {row.externalCode}　CSV 第 {row.line} 行　档案：{code}{target?' · V'+target.revision:''}</p>
    <Grid primaryKey="code" compact loading={detail.loading} items={target?labels:[]}>
      <Table.Column title="字段" dataIndex="title"/>
      <Table.Column title="来源报值" cell={(_,i,f)=>value(row.values,f.code)}/>
      {row.check?.translations?.length>0&&<Table.Column title="字典转换" cell={(_,i,f)=>{
        const m=row.check.translations.find(m=>m.field===f.code);return m?m.standard+' · V'+m.ruleVersion:'—';
      }}/>}
      <Table.Column title="生效值" cell={(_,i,f)=>value(target.values,f.code)}/>
      <Table.Column title="匹配依据" cell={(_,i,f)=>hit?.fields.includes(f.code)?'唯一标识一致':'—'}/>
    </Grid>
    {target && <p>{canLink?'仅关联本行外部编码，不覆盖档案字段；其他行不随此申请提交。':
      hit?(hit.consistent?'档案版本或状态已变，请重新校验。':'唯一标识存在冲突，请核实来源数据。'):'名称命中仅供核对，不能据此关联来源。'}</p>}
    {canLink && <div className="actions">
      <Input aria-label="独立关联批次号" placeholder="独立关联批次号" maxLength={64} value={key} disabled={busy} onChange={v=>{setKey(v);mark(false);fail('');}}/>
      <Button type="primary" loading={busy} disabled={!key.trim()||key.trim().toUpperCase()===originalKey.trim().toUpperCase()} onClick={proceed}>
        {ready?'生成关联草稿':'预检单行关联'}</Button>
    </div>}
    {ready && <Message type="notice" title="预检通过。生成草稿后仍须提交、审核才会生效。"/>}
  </Dialog>;
}
