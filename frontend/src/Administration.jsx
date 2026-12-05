// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import React, {useRef,useState} from 'react';
import {Button, Checkbox, Dialog, Input, Message, Table} from '@alifd/next';
import {api,auditLabels,date,downloadCsv,Failure,Grid,Heading,operations,Pager,Pick,Refresh,roles,Status,types,useQuery} from './client.jsx';
import {parseCsv} from './csv.mjs';
import {ImportMatch} from './ImportMatch.jsx';
import {ChoiceMappings} from './ChoiceMappings.jsx';
import {ModelImpact} from './ModelImpact.jsx';
import {ModelComparison} from './ModelComparison.jsx';
import {DraftJournal} from './DraftJournal.jsx';
import {decimalRange} from './modelRules.mjs';
import {isSampleNote} from './auditCopy.mjs';

const field = () => ({code:'',title:'',type:'TEXT',required:false,unique:false,options:'',referenceDomain:null});
const domains = models => models.map(model=>({label:model.title,value:model.code}));
const nameRules={EXACT:'规范化名称一致',CN_COMPANY:'中文企业名称主体一致'};
const sourceOrder=f=>[f.authoritySource,...(f.fallbackSources||[])].filter(Boolean).join(' → ')||'—';
const licensed = {'INGEST_API':'接入 API','CHANGE_FEED':'变更订阅'};

function FormDialog({title,children,onClose,onSave,confirm='保存'}) {
  const [busy,setBusy]=useState(false), [error,fail]=useState('');
  async function save(event) {
    event.preventDefault();
    if (busy) return;
    setBusy(true);fail('');
    try {await onSave();}
    catch(e){fail(e.message);}
    finally{setBusy(false);}
  }
  return <Dialog visible className="editor" style={{width:660}} title={title} footer={false} onClose={onClose}
    closeMode={busy?[]:['close','esc','mask']}>
    <form className="form-grid" onSubmit={save}><Failure error={error}/>{children}
      <div className="footer-actions"><Button onClick={onClose} disabled={busy}>取消</Button>
        <Button htmlType="submit" type="primary" loading={busy}>{confirm}</Button></div>
    </form>
  </Dialog>;
}

export function Models({models,model,actor,reload,selected,onSelect:select,pair,onCompare}) {
  const [form,set]=useState(null);
  const [tick,bump]=useState(0),[impact,inspect]=useState(null),[error,fail]=useState(''),[busy,wait]=useState(false);
  const [before,setBefore]=useState(2147483647),[draftDiff,viewDraftDiff]=useState(false);
  const [discarding,confirmDiscard]=useState(false);
  const [journal,openJournal]=useState(null);
  const [impactList,showImpactList]=useState('');
  const path='/models/'+model.code;
  const draft=useQuery(actor.role==='ADMIN'?path+'/draft':null,tick);
  const sources=useQuery(form && actor.role==='ADMIN'?'/sources':null,tick);
  const history=useQuery(path+'/versions?before='+before,tick);
  const validSelection=selected!=null&&/^[1-9]\d{0,9}$/.test(String(selected))&&Number(selected)<=model.version;
  const snapshot=useQuery(validSelection?path+'/versions/'+Number(selected):null,0);
  function revise(){
    const initial=draft.data?.model||model;
    set({...initial,revising:true,reason:draft.data?.reason||'',token:draft.data?.token||null,
      fields:initial.fields.map(f=>({...f,locked:model.fields.some(x=>x.code===f.code),options:(f.choices||[]).join(',')}))});
  }
  async function checkOrPublish(publish){
    wait(true);fail('');
    try{
      const token=draft.data.token;
      if(publish){
        await api(path+'/publish?token='+token,{method:'POST'});
        inspect(null);setBefore(2147483647);bump(n=>n+1);reload(model.code);Message.success('模型已发布');
      }else inspect({...await api(path+'/impact?token='+token),token});
    }catch(e){inspect(null);fail(e.message);}finally{wait(false);}
  }
  function patch(values){set(old=>({...old,...values}));}
  function update(index,values){patch({fields:form.fields.map((item,i)=>i===index?{...item,...values}:item)});}
  async function create(){
    const body={code:form.code,title:form.title,version:form.version,nameRule:form.nameRule||'EXACT',fields:form.fields.map(({options,locked,...item})=>({
      ...item,minimum:item.type==='DECIMAL'?item.minimum?.trim()||null:null,
      maximum:item.type==='DECIMAL'?item.maximum?.trim()||null:null,
      choices:item.type==='CHOICE'?options.split(/[，,]/).map(x=>x.trim()):[],
      referenceDomain:item.type==='REFERENCE'?item.referenceDomain:null,
    }))};
    if(form.revising){
      await api(path+'/draft',{method:'PUT',body:{model:body,reason:form.reason,token:form.token}});
      set(null);inspect(null);fail('');bump(n=>n+1);Message.success('修订草稿已保存');return;
    }
    const saved=await api('/models',{method:'POST',body});
    set(null);reload(saved.code);Message.success('模型已启用');
  }
  return <>
    <Heading title={'数据模型 · V'+model.version} actions={actor.role==='ADMIN' && <>
      <Button disabled={draft.loading||busy||!!draft.error} onClick={revise}>{draft.data?'编辑修订草稿':'修订模型'}</Button>
      <Button type="primary" onClick={()=>set({code:'',title:'',fields:[]})}>新建数据域</Button></>}/>
    <Failure error={error||draft.error}/>
    <p>重复候选规则：{nameRules[model.nameRule]}</p>
    {draft.data && <section className="section"><h2>修订草稿 · 基于 V{draft.data.model.version}</h2>
      <p>{draft.data.reason}</p><div className="actions"><Button loading={busy} onClick={()=>checkOrPublish(false)}>检查发布影响</Button>
      <Button onClick={()=>viewDraftDiff(true)}>查看草稿变更</Button>
      <Button disabled={busy} onClick={()=>confirmDiscard(true)}>撤销草稿</Button>
      {impact?.token===draft.data.token && <Button type="primary" disabled={busy||impact.incompatible>0||impact.openChanges>0||impact.mappingBlockers?.length>0}
        onClick={()=>checkOrPublish(true)}>发布 V{draft.data.model.version+1}</Button>}</div>
      {impact?.token===draft.data.token && <><p>生效档案 {impact.activeRecords} 条，不兼容 {impact.incompatible} 条；未办结申请 {impact.openChanges} 条。</p>
        {impact.mappingBlockers?.length>0&&<details><summary>来源字典冲突（{impact.mappingBlockers.length}）</summary>
          <p>请先在数据导入的来源字典中调整或停用相关映射。</p><ul>{impact.mappingBlockers.map(v=><li key={v}>{v}</li>)}</ul></details>}
        <div className="actions">
          {impact.incompatible>0 && <Button onClick={()=>showImpactList('records')}>查看不兼容档案</Button>}
          {impact.openChanges>0 && <Button onClick={()=>showImpactList('changes')}>查看未办结申请</Button>}
        </div>
        {impactList && <ModelImpact model={model} token={impact.token} kind={impactList} close={()=>showImpactList('')}/>}</>}
    </section>}
    <Grid items={[{code:'CODE',title:'记录编码',type:'TEXT',required:true,unique:true},{code:'NAME',title:'名称',type:'TEXT',required:true},...model.fields]} primaryKey="code">
      <Table.Column title="字段编码" dataIndex="code"/><Table.Column title="字段名称" dataIndex="title"/>
      <Table.Column title="类型" dataIndex="type" cell={value=>types[value]}/>
      <Table.Column title="必填" dataIndex="required" cell={value=>value?'是':'否'}/>
      <Table.Column title="唯一" dataIndex="unique" cell={value=>value?'是':'否'}/>
      <Table.Column title="来源优先顺序" cell={(_,i,f)=>sourceOrder(f)}/>
      <Table.Column title="规则" cell={(_,i,row)=>decimalRange(row)||row.referenceDomain||row.choices?.join('、')||'—'}/>
    </Grid>
    <section className="section"><div className="filters"><h2>发布历史</h2><span className="grow"/>
      {actor.role==='ADMIN'&&<Button onClick={()=>openJournal({})}>草稿记录</Button>}
      {model.version>1&&<Button onClick={()=>onCompare(model.version-1,model.version)}>对比模型版本</Button>}</div><Failure error={history.error}/>
      <Grid items={history.data} loading={history.loading} primaryKey="model_version">
        <Table.Column title="版本" dataIndex="model_version" cell={v=><Button text type="primary" onClick={()=>select(v)}>V{v}</Button>}/>
        <Table.Column title="发布人" dataIndex="publisher" cell={v=>v||'—'}/><Table.Column title="时间" dataIndex="published_at" cell={date}/>
        <Table.Column title="原因" dataIndex="reason"/></Grid>
      {before!==2147483647 && <Button onClick={()=>setBefore(2147483647)}>返回最新</Button>}
      {history.data?.length===25 && history.data.at(-1).model_version>1 && <Button onClick={()=>setBefore(history.data.at(-1).model_version)}>更早版本</Button>}
    </section>
    {draftDiff&&draft.data&&<ModelComparison model={model} draft={draft.data} onClose={()=>viewDraftDiff(false)}/>}
    {pair&&<ModelComparison key={pair.from+'/'+pair.to} model={model} initialFrom={pair.from} initialTo={pair.to} onPair={onCompare} onClose={()=>onCompare()}/>}
    {discarding && <Dialog visible title="撤销未发布的模型草稿？" onCancel={()=>confirmDiscard(false)} onClose={()=>confirmDiscard(false)}
      okProps={{loading:busy}} onOk={async()=>{wait(true);try{await api(path+'/discard?token='+draft.data.token,{method:'POST'});inspect(null);bump(n=>n+1);}
        catch(e){fail(e.message);}finally{confirmDiscard(false);wait(false);}}}>已发布的版本不受影响。</Dialog>}
    {selected && <Dialog visible title={'模型定义 · V'+selected} footer={false} onClose={()=>select(null)} className="editor">
      {!validSelection&&<Failure error="所选模型版本无效或尚未发布"/>}
      {validSelection&&Number(selected)>1&&<Button onClick={()=>onCompare(Number(selected)-1,Number(selected))}>对比上一版</Button>}
      {validSelection&&actor.role==='ADMIN'&&Number(selected)>1&&<Button onClick={()=>openJournal({published:selected})}>查看本版草稿记录</Button>}
      {snapshot.data && <p>重复候选规则：{nameRules[snapshot.data.nameRule]}</p>}
      <Failure error={snapshot.error}/><Grid items={snapshot.data?.fields} loading={snapshot.loading} primaryKey="code">
        <Table.Column title="编码" dataIndex="code"/><Table.Column title="名称" dataIndex="title"/>
        <Table.Column title="类型" dataIndex="type" cell={v=>types[v]}/>
        <Table.Column title="来源优先顺序" cell={(_,i,f)=>sourceOrder(f)}/>
        <Table.Column title="约束" cell={(_,i,f)=>[f.required?'必填':'选填',f.unique?'唯一':'',decimalRange(f)||f.referenceDomain||f.choices?.join('、')].filter(Boolean).join('；')}/>
      </Grid></Dialog>}
    {journal&&actor.role==='ADMIN'&&<DraftJournal domain={model.code} published={journal.published} onClose={()=>openJournal(null)}
      onVersion={v=>{openJournal(null);select(v);}}/>}
    {form && <FormDialog title={form.revising?'修订模型':'新建数据域'} confirm={form.revising?'保存草稿':'启用模型'} onClose={()=>set(null)} onSave={create}>
      <p className="hint">记录编码和名称已内置。</p>
      <Failure error={sources.error}/>
      {form.revising && <label><span>修订原因 *</span><Input value={form.reason} onChange={reason=>patch({reason})} maxLength={500}/></label>}
      <label><span>数据域编码 *</span><Input disabled={form.revising} aria-label="数据域编码" value={form.code} onChange={code=>patch({code})} maxLength={40}/></label>
      <label><span>名称 *</span><Input aria-label="数据域名称" value={form.title} onChange={title=>patch({title})} maxLength={100}/></label>
      <label><span>重复候选规则</span><Pick label="重复候选规则" value={form.nameRule||'EXACT'} options={Object.entries(nameRules).map(([value,label])=>({value,label}))}
        onChange={nameRule=>patch({nameRule})}/></label>
      {form.nameRule==='CN_COMPANY' && <p className="hint">忽略末尾的“股份有限公司”“有限责任公司”或“有限公司”，名称主体至少含四个汉字。仅提示候选，不自动合并。</p>}
      <div className="fields">{form.fields.map((item,index)=><section key={index} className="section">
        <div className="field-line">
          <Input disabled={item.locked} aria-label="字段编码" placeholder="字段编码" value={item.code} onChange={code=>update(index,{code})} maxLength={40}/>
          <Input aria-label="字段名称" placeholder="字段名称" value={item.title} onChange={title=>update(index,{title})} maxLength={100}/>
          <Pick disabled={item.locked} label="字段类型" value={item.type} options={Object.entries(types).map(([value,label])=>({value,label}))} onChange={type=>update(index,{type,minimum:'',maximum:''})}/>
          <Button disabled={item.locked} warning text onClick={()=>patch({fields:form.fields.filter((_,i)=>i!==index)})}>移除</Button>
        </div>
        <div className="actions">
          <Checkbox checked={item.required} disabled={!item.required&&item.type==='REFERENCE'&&item.referenceDomain===form.code.trim().toUpperCase()} onChange={required=>update(index,{required})}>必填</Checkbox>
          <Checkbox disabled={item.locked} checked={item.unique} onChange={unique=>update(index,{unique})}>唯一</Checkbox>
        </div>
        <label><span>权威来源</span><Pick label={'字段 '+(index+1)+' 权威来源'} value={item.authoritySource||undefined}
          placeholder="不限来源" hasClear options={(sources.data||[]).map(s=>({value:s.code,label:s.title+' · '+s.code}))}
          onChange={v=>update(index,{authoritySource:v||null,fallbackSources:v?(item.fallbackSources||[]).filter(s=>s!==v):[]})}/></label>
        {item.authoritySource && <><label><span>备选来源（依次取值）</span><Pick
          label={'字段 '+(index+1)+' 追加备选来源'} placeholder="选择并追加" value={null}
          disabled={(item.fallbackSources||[]).length>=4} options={(sources.data||[]).filter(s=>s.code!==item.authoritySource&&!(item.fallbackSources||[]).includes(s.code)).map(s=>({value:s.code,label:s.title+' · '+s.code}))}
          onChange={s=>s&&update(index,{fallbackSources:[...(item.fallbackSources||[]),s]})}/></label>
          {(item.fallbackSources||[]).map((s,pos,order)=><div className="actions" key={s}><span>{pos+2}. {s}</span>
            <Button text disabled={!pos} onClick={()=>{const arr=[...order];[arr[pos-1],arr[pos]]=[arr[pos],arr[pos-1]];update(index,{fallbackSources:arr});}}>上移</Button>
            <Button text onClick={()=>update(index,{fallbackSources:order.filter(x=>x!==s)})}>移除</Button></div>)}</>}
        {item.type==='CHOICE' && <Input aria-label="字典项" placeholder="以逗号分隔" value={item.options} onChange={options=>update(index,{options})}/>}
        {item.type==='DECIMAL' && <div className="decimal-bounds">
          <label><span>数值下限（含）</span><Input aria-label={'字段 '+(index+1)+' 数值下限'} placeholder="不限" value={item.minimum||''}
            maxLength={26} onChange={minimum=>update(index,{minimum})}/></label>
          <label><span>数值上限（含）</span><Input aria-label={'字段 '+(index+1)+' 数值上限'} placeholder="不限" value={item.maximum||''}
            maxLength={26} onChange={maximum=>update(index,{maximum})}/></label>
        </div>}
        {item.type==='REFERENCE' && <Pick disabled={item.locked} label="引用域" placeholder="请选择引用域" value={item.referenceDomain} options={[
          ...domains(models.filter(m=>m.code!==form.code)),...(form.code.trim()?[{label:'当前数据域（父子层级）',value:form.code.trim().toUpperCase()}]:[]),
        ]} onChange={referenceDomain=>update(index,{referenceDomain,...(referenceDomain===form.code.trim().toUpperCase()?{required:false}:{})})}/>}
      </section>)}</div>
      <div><Button disabled={form.fields.length>=20} onClick={()=>patch({fields:[...form.fields,field()]})}>新增字段</Button></div>
    </FormDialog>}
  </>;
}

export function Imports({model,actor,onChange,initialBatch,onCloseBatch,batchesOnly,onBatches}) {
  const [dictionary,showDictionary]=useState(false);
  const [tick,bump]=useState(0), [registration,register]=useState(null), [source,select]=useState(null);
  const [key,setKey]=useState(''), [draft,setDraft]=useState(''), [rows,preview]=useState(null);
  const [error,fail]=useState(''), [busy,wait]=useState(false), [receipt,report]=useState(null);
  const [page,setPage]=useState(1), [batch,openBatch]=useState(null), [changes,setChanges]=useState(0);
  const [quality,setQuality]=useState(null), [fileName,setFileName]=useState('');
  const [errorsOnly,setErrorsOnly]=useState(false);
  const [match,setMatch]=useState(null),[linked,setLinked]=useState(null);
  const [mode,setMode]=useState('NORMAL');
  const filePicker=useRef(null);
  const list=useQuery(batchesOnly?null:'/sources',tick);
  const history=useQuery(batchesOnly?'/imports?'+new URLSearchParams({domain:model.code,page}):null,changes);
  const batchId=batch?.id||initialBatch;
  const batchRows=useQuery(batchId?'/imports/'+encodeURIComponent(batchId):null,changes);
  const keyList=model.fields.map(item=>item.code);
  const uniqueFields=model.fields.filter(item=>item.unique);
  const linking=mode==='LINK';
  const heading=['EXTERNAL_CODE','CODE','NAME',...keyList];
  const checkedRows=(rows||[]).map((row,i)=>({...row,check:quality?.rows[i]}));
  const errorRows=checkedRows.filter(row=>row.check?.issues.some(issue=>issue.severity==='ERROR'));
  function invalidate(){
    preview(null);setQuality(null);report(null);fail('');setErrorsOnly(false);setLinked(null);setMatch(null);
  }
  async function readFile(event){
    const file=event.target.files?.[0];
    if (!file) return;
    invalidate();setDraft('');setFileName('');wait(true);
    try{
      if (file.size>512*1024) throw Error('文件不能超过 512 KiB');
      setDraft(new TextDecoder('utf-8',{fatal:true}).decode(await file.arrayBuffer()));
      setFileName(file.name);
    }catch(e){fail('无法读取 UTF-8 CSV：'+e.message);}
    finally{event.target.value='';wait(false);}
  }
  const payload=list=>({source,domain:model.code,modelVersion:model.version,batchKey:key.trim(),rows:list.map(({line,...row})=>row),
    ...(linking?{linkExisting:true}:{})});
  async function check(){
    if(busy)return;
    invalidate();wait(true);
    try{
      const parsed=parseCsv(draft,keyList,{withLine:true});
      const report=await api('/imports/preview',{method:'POST',body:payload(parsed)});
      preview(parsed);setQuality(report);
    } catch(e){fail(e.message);}
    finally{wait(false);}
  }
  async function upload(){
    if(busy) return;
    wait(true);fail('');report(null);
    try{
      if(!source||!key.trim()) throw Error('请选择来源并填写批次号');
      report(await api('/imports',{method:'POST',body:{...payload(rows),mappingVersion:quality?.mappingVersion}}));
      setPage(1);setChanges(value=>value+1);
      Message.success('批次已入库');
    }catch(e){fail(e.message);}
    finally{wait(false);}
  }
  return <>
    <Heading title={batchesOnly?'导入批次':'数据导入'} actions={!batchesOnly && <><Button onClick={onBatches}>导入批次</Button>{actor.role==='ADMIN' && <Button onClick={()=>register({code:'',title:''})}>登记来源</Button>}</>}/>
    {!batchesOnly && <>
    <Failure error={list.error || error}/>
    {linked && <Message type="success" title={'单行关联草稿已生成 · '+linked.batchKey}>
      原 CSV 未提交。请移出单独办理的行，再预检其余记录。
      <Button text type="primary" onClick={()=>onChange(linked.changeIds[0])}>查看关联申请</Button>
    </Message>}
    <div className="filters">
      <Pick label="来源系统" placeholder="选择来源系统" value={source} disabled={busy} options={(list.data||[]).map(item=>({label:item.title,value:item.code}))} onChange={v=>{select(v);invalidate();}}/>
      <Input aria-label="批次编号" placeholder="批次编号" value={key} maxLength={64} disabled={busy} onChange={v=>{setKey(v);invalidate();}}/>
      {uniqueFields.length>0 && <Pick label="导入方式" value={mode} disabled={busy}
        options={[{value:'NORMAL',label:'新增 / 修订'},{value:'LINK',label:'仅关联来源'}]}
        onChange={value=>{setMode(value);invalidate();}}/>}
      <Button onClick={()=>downloadCsv(model.code+'-导入模板.csv',heading.join(',')+'\n')}>下载模板</Button>
      <Button disabled={!source||busy} onClick={()=>showDictionary(true)}>来源字典</Button>
    </div>
    {dictionary&&<ChoiceMappings model={model} source={source} actor={actor} onClose={()=>showDictionary(false)} onUpdate={invalidate}/>}
    {linking && <Message type="notice" className="notice" title="审批通过后只关联外部编码，不覆盖档案属性">
      CODE 填生效的黄金编码，至少填写一个与档案一致的唯一字段：{uniqueFields.map(field=>field.title+'（'+field.code+'）').join('、')}。
    </Message>}
    <div className="actions import-file">
      <input ref={filePicker} hidden type="file" accept=".csv,text/csv" onChange={readFile}/>
      <Button disabled={busy} onClick={()=>filePicker.current?.click()}>选择 CSV 文件</Button>
      {fileName && <span className="muted" role="status">{fileName}</span>}
    </div>
    <label className="hint" htmlFor="import-csv">粘贴 CSV（每批最多 100 条）</label>
    <Input.TextArea id="import-csv" className="full-width" aria-label="粘贴 CSV" placeholder={heading.join(',')} value={draft} disabled={busy}
      onChange={v=>{setDraft(v);setFileName('');invalidate();}} rows={6}/>
    <div className="actions import-actions">
      <Button disabled={!source||!key.trim()||!draft.trim()||busy} onClick={check}>校验并预览</Button>
      <Button type="primary" disabled={busy||!quality?.ready||Boolean(receipt)} onClick={upload}>{quality?.replay?'取回原批次':'生成草稿'}</Button>
    </div>
    {quality && !receipt && <Message className="notice" type={quality.ready?'success':'warning'}
      title={quality.replay?'该批次已入库。':quality.ready?'校验通过。':
        '共 '+checkedRows.length+' 条，'+errorRows.length+' 条有错误。请按 CSV 行号修正后重新校验。'}/>}
    {receipt && <Message type="success" title={(receipt.replay?'已存在的批次':'已生成草稿')+' · '+receipt.changeIds.length+' 条'}>
      <Button text type="primary" onClick={()=>openBatch({id:receipt.id,batch_key:receipt.batchKey})}>查看批次及申请</Button>
    </Message>}
    {errorRows.length>0 && <div className="actions import-actions"><Checkbox checked={errorsOnly} onChange={setErrorsOnly}>仅看错误行（{errorRows.length}）</Checkbox></div>}
    {rows&&<Grid items={errorsOnly?errorRows:checkedRows} primaryKey="line" compact>
      <Table.Column title="CSV 行号" dataIndex="line" width={88}/><Table.Column title="外部编码" dataIndex="externalCode" width={115}/>
      <Table.Column title="记录编码" dataIndex="businessCode" width={115}/><Table.Column title="名称" cell={(_,i,row)=>row.values.NAME}/>
      <Table.Column title="操作类型" width={100} cell={(_,i,row)=>operations[row.check?.operation]||'—'}/>
      <Table.Column title="校验结果" cell={(_,i,row)=>{
        const check=row.check;
        if(!check)return '已入库';
        return check.issues.length ? <div className="cell-wrap">{check.issues.map((issue,j)=>
          <div key={j}>{issue.severity==='ERROR'?'错误':'提示'}：{issue.message}</div>)}
          {(check.identityHits||[]).map(hit=><Button text type="primary" key={hit.code}
            onClick={()=>setMatch({row,code:hit.code,hit})}>{hit.consistent?'核对唯一标识':'核对冲突标识'} · {hit.code}</Button>)}
          {check.candidates.filter(code=>!(check.identityHits||[]).some(hit=>hit.code===code)).map(code=>
            <Button text type="primary" key={code} onClick={()=>setMatch({row,code})}>核对名称 · {code}</Button>)}</div> : '通过';
      }}/>
    </Grid>}
    {match && <ImportMatch {...match} model={model} source={source} originalKey={key} onClose={()=>setMatch(null)}
      onCreated={saved=>{invalidate();setLinked(saved);setChanges(v=>v+1);}}/>}
    </>}
    {batchesOnly && <section><Failure error={history.error}/>
      <Grid items={history.data?.items} loading={history.loading}>
        <Table.Column title="批次号" dataIndex="batch_key"/>
        <Table.Column title="来源" dataIndex="source_code"/>
        <Table.Column title="条数" dataIndex="row_count"/>
        <Table.Column title="入库时间" dataIndex="created_at" cell={date}/>
        <Table.Column title="操作" cell={(_,i,item)=><Button text type="primary" onClick={()=>openBatch(item)}>查看明细</Button>}/>
      </Grid>
      <Pager data={history.data} onPage={setPage}/>
    </section>}
    {batchId && <Dialog visible title={batch?'导入明细 · '+batch.batch_key:'导入明细'} style={{width:760}} className="editor"
      onClose={()=>{openBatch(null);if(initialBatch)onCloseBatch();}} footer={false}>
      <Failure error={batchRows.error}/>
      <Grid items={batchRows.data} loading={batchRows.loading} primaryKey="external_code">
        <Table.Column title="外部编码" dataIndex="external_code"/>
        <Table.Column title="记录编码" dataIndex="business_code"/>
        <Table.Column title="申请状态" dataIndex="lifecycle" cell={value=><Status value={value}/>}/>
        <Table.Column title="原始属性" dataIndex="input_json" cell={value=><span className="cell-wrap">{value}</span>}/>
        <Table.Column title="操作" width={90} cell={(_,i,row)=><Button text type="primary" onClick={()=>onChange(row.change_id)}>查看申请</Button>}/>
      </Grid>
    </Dialog>}
    {registration && <FormDialog title="登记来源系统" onClose={()=>register(null)} onSave={async()=>{
      const saved=await api('/sources',{method:'POST',body:registration});bump(v=>v+1);select(saved.code);register(null);
    }}>
      <label><span>来源编码 *</span><Input aria-label="来源编码" maxLength={40} value={registration.code} onChange={code=>register({...registration,code})}/></label>
      <label><span>来源名称 *</span><Input aria-label="来源名称" maxLength={100} value={registration.title} onChange={title=>register({...registration,title})}/></label>
    </FormDialog>}
  </>;
}

export function Accounts({models,addons}) {
  const [tick,bump]=useState(0),[form,set]=useState(null),[confirm,verify]=useState(null);
  const result=useQuery('/accounts',tick);
  const sources=useQuery(addons.INGEST_API?'/sources':null,0);
  const roleOptions=['STEWARD','REVIEWER','READER',...(addons.INGEST_API?['INGEST']:[]),...(addons.CHANGE_FEED?['CONSUMER']:[])];
  function patch(change){set(old=>({...old,...change}));}
  return <>
    <Heading title="用户与权限" actions={<Button type="primary" onClick={()=>set({username:'',password:'',role:'STEWARD',scope:''})}>新建账号</Button>}/>
    <Failure error={result.error}/>
    <Grid items={result.data} loading={result.loading} primaryKey="username">
      <Table.Column title="账号" dataIndex="username"/><Table.Column title="角色" dataIndex="role_code" cell={v=>roles[v]}/>
      <Table.Column title="数据域" dataIndex="domain_scope" cell={v=>v||'全部'}/>
      <Table.Column title="来源范围" dataIndex="source_scope" cell={v=>v||'—'}/>
      <Table.Column title="状态" dataIndex="enabled" cell={v=><Status value={v?'ACTIVE':'RETIRED'} label={v?'已启用':'已停用'}/>}/>
      <Table.Column title="操作" cell={(_,i,row)=>row.username==='admin'?'—':
        <Button text type={row.enabled?'normal':'primary'} warning={row.enabled} onClick={()=>verify(row)}>{row.enabled?'停用':'启用'}</Button>}/>
    </Grid>
    {form&&<FormDialog title="新建账号" onClose={()=>set(null)} onSave={async()=>{
      await api('/accounts',{method:'POST',body:form});set(null);bump(v=>v+1);
    }}>
      <label><span>登录账号 *</span><Input aria-label="新建账号名称" value={form.username} onChange={username=>patch({username})} maxLength={64}/></label>
      <label><span>初始密码 *</span><Input.Password aria-label="初始密码" autoComplete="new-password" value={form.password} onChange={password=>patch({password})}/></label>
      <label><span>角色 *</span><Pick label="角色" value={form.role} options={roleOptions.map(value=>({value,label:roles[value]}))} onChange={role=>patch({role})}/></label>
      <label><span>数据域</span><Pick label="账号数据域" value={form.scope} options={[{value:'',label:'全部（业务账号）'},...domains(models)]} onChange={scope=>patch({scope})}/></label>
      {form.role==='INGEST' && <label><span>来源系统 *</span><Pick label="接入账号来源" value={form.sourceScope}
        options={(sources.data||[]).map(item=>({value:item.code,label:item.title}))} onChange={sourceScope=>patch({sourceScope})}/></label>}
    </FormDialog>}
    {confirm&&<FormDialog title={(confirm.enabled?'停用':'启用')+' '+confirm.username} confirm="确认" onClose={()=>verify(null)} onSave={async()=>{
      await api('/accounts/'+encodeURIComponent(confirm.username)+'/status',{method:'PUT',body:{enabled:!confirm.enabled}});
      verify(null);bump(v=>v+1);
    }}>{confirm.enabled && <p>停用后，该账号将立即退出登录。</p>}</FormDialog>}
  </>;
}

export function Addons({addons}) {
  return <>
    <Heading title="扩展授权"/>
    <Grid items={Object.entries(licensed).map(([id,name])=>({id,name,active:addons[id]}))}>
      <Table.Column title="模块" dataIndex="name"/><Table.Column title="授权状态" dataIndex="active"
        cell={v=><Status value={v?'ACTIVE':'RETIRED'} label={v?'已开通':'未开通'}/>}/>
      <Table.Column title="用途" cell={(_,i,row)=>row.id==='INGEST_API'?'批量导入外部数据':'订阅已发布的变更'}/>
    </Grid>
  </>;
}

export function PublicationFeed({model}) {
  const [tick,bump]=useState(0),[before,setBefore]=useState(0),[cursor,setCursor]=useState('0');
  const [page,setPage]=useState(1);
  const monitor=useQuery('/feed-monitor?'+new URLSearchParams({domain:model.code,page}),tick);
  const feed=useQuery('/integrations/feed?'+new URLSearchParams({domain:model.code,cursor:before,limit:50}),tick);
  return <>
    <Heading title="发布记录" actions={<Refresh onClick={()=>bump(v=>v+1)} loading={feed.loading}/>}/>
    <h2>订阅方回执</h2>
    <Failure error={monitor.error}/>
    <Grid items={monitor.data?.items} loading={monitor.loading} primaryKey="username" empty="本域未配置订阅账号">
      <Table.Column title="订阅账号" dataIndex="username"/>
      <Table.Column title="状态" cell={(_,i,r)=>!r.enabled?'账号停用':r.initial_cutoff!=null&&r.initial_finished==null?
        (r.initial_error?({TARGET_UNAVAILABLE:'初始化：目标不可用',DATA_INVALID:'初始化：数据校验失败',TARGET_REJECTED:'初始化：目标拒绝处理'}[r.initial_error]||'初始化失败'):r.initial_pending==null?'初始化待领取':'初始化待确认'):
        r.ack_cursor==null?'未启用回执':r.error_code?
        ({TARGET_UNAVAILABLE:'目标不可用',DATA_INVALID:'数据校验失败',TARGET_REJECTED:'目标拒绝处理'}[r.error_code]||'处理失败'):
        r.pending_end!=null?'等待回执':r.backlog>0?'待领取':'已追平'}/>
      <Table.Column title="已确认游标" dataIndex="ack_cursor" cell={v=>v??'—'}/>
      <Table.Column title="初始化复制" cell={(_,i,r)=>r.initial_cutoff==null?'—':('截点 '+r.initial_cutoff+' · 已应用 '+r.initial_applied+' 条')}/>
      <Table.Column title="未确认条数" dataIndex="backlog" cell={v=>v??'—'}/>
      <Table.Column title="本批条数" cell={(_,i,r)=>r.initial_pending??r.pending_count??'—'}/>
      <Table.Column title="最近确认时间" dataIndex="ack_at" cell={date}/>
      <Table.Column title="操作" cell={(_,i,r)=>r.backlog>0?<Button text type="primary"
        onClick={()=>{setBefore(r.ack_cursor);setCursor(String(r.ack_cursor));bump(v=>v+1);document.getElementById('feed-events')?.scrollIntoView();}}>查看未确认事件</Button>:'—'}/>
    </Grid>
    <Pager data={monitor.data} onPage={setPage}/>
    <h2 id="feed-events">发布事件</h2>
      <div className="filters"><Input aria-label="起始游标" value={cursor} onChange={setCursor}/>
        <Button onClick={()=>setBefore(cursor)}>查询游标</Button><Button disabled={!feed.data?.items.length}
          onClick={()=>{setCursor(String(feed.data.nextCursor));setBefore(feed.data.nextCursor);}}>下一批</Button></div>
      <Failure error={feed.error}/>
      <Grid items={feed.data?.items} loading={feed.loading} primaryKey="eventId">
        <Table.Column title="序号" dataIndex="eventId"/><Table.Column title="编码" dataIndex="code"/>
        <Table.Column title="变更申请" cell={(_,i,r)=>r.changeId?<Button text type="primary"
          onClick={()=>{location.hash='changes?'+new URLSearchParams({domain:model.code,change:r.changeId});}}>{operations[r.operation]||'查看申请'}</Button>:'—'}/>
        <Table.Column title="版本" dataIndex="revision"/><Table.Column title="状态" dataIndex="status" cell={v=><Status value={v}/>}/>
        <Table.Column title="发布时间" dataIndex="createdAt" cell={date}/>
      </Grid>
  </>;
}

function AuditNote({action,detail}){
  const [open,setOpen]=useState(false);
  if(isSampleNote(action,detail))return <><Button text type="primary" aria-expanded={open}
    onClick={()=>setOpen(!open)}>{open?'收起演示备注':'查看演示备注'}</Button>{open && <div className="cell-wrap">{detail}</div>}</>;
  if(action==='CHANGE_CREATE')return operations[detail]||detail;
  if(action==='ACCOUNT_CREATE')return roles[detail]||detail;
  return <span className="cell-wrap">{detail||'—'}</span>;
}

export function Audit(){
  const [cursors,set]=useState(['']), [tick,bump]=useState(0);
  const result=useQuery('/audit'+(cursors.at(-1)?'?before='+cursors.at(-1):''),tick);
  return <>
    <Heading title="操作审计" actions={<Refresh onClick={()=>bump(v=>v+1)} loading={result.loading}/>}/>
    <Failure error={result.error}/>
    <Grid items={result.data} loading={result.loading} primaryKey="event_id">
      <Table.Column title="时间" dataIndex="created_at" cell={date} width={170}/>
      <Table.Column title="操作人" dataIndex="username" width={140}/>
      <Table.Column title="操作" dataIndex="action_code" width={160} cell={value=>auditLabels[value]||value}/>
      <Table.Column title="对象标识" dataIndex="object_id" width={290}/>
      <Table.Column title="操作详情" dataIndex="detail" cell={(detail,i,row)=><AuditNote key={row.event_id} action={row.action_code} detail={detail}/>}/>
    </Grid>
    <div className="pager"><Button disabled={cursors.length===1||result.loading} onClick={()=>set(cursors.slice(0,-1))}>上一页</Button>
      <Button disabled={result.data?.length!==50||result.loading} onClick={()=>set([...cursors,result.data.at(-1).event_id])}>下一页</Button></div>
  </>;
}

export function Password({onClose,onDone}){
  const [form,set]=useState({oldPassword:'',newPassword:''});
  return <FormDialog title="修改密码" confirm="修改并退出" onClose={onClose} onSave={async()=>{
    await api('/password',{method:'PUT',body:form});onDone();
  }}>
    <label><span>当前密码 *</span><Input.Password aria-label="当前密码" autoComplete="current-password" value={form.oldPassword} onChange={oldPassword=>set({...form,oldPassword})}/></label>
    <label><span>新密码 *</span><Input.Password aria-label="新密码" autoComplete="new-password" value={form.newPassword} onChange={newPassword=>set({...form,newPassword})}/></label>
  </FormDialog>;
}
