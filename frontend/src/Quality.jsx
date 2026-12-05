// 上海如静知华信息科技有限公司 · https://www.zhuatech.cn/
import React,{useEffect,useRef,useState} from 'react';
import {Button,Checkbox,Dialog,Input,Table} from '@alifd/next';
import {RepairValue,BatchEditor,BatchHistory,BatchDetail} from './RepairBatches.jsx';
import {api,date,Failure,Grid,Heading,Pager,Pick,Refresh,Status,useQuery} from './client.jsx';

const states={RUNNING:'待完成',FINISHED:'已完成',CANCELLED:'已终止'};
const gaps={MISSING:'待补录',FILLED:'已补齐',RETIRED:'已停用',MERGED:'已合并'};
const ratio=r=>r.examined?((r.examined-r.missing)*100/r.examined).toFixed(1)+'%':'—';

/** 页面离开只停止领取下一段；已提交的检查点可安全续办。 */
export function Quality({model,actor,runId,batchId,onRun,onBatch,onMaster,onChange}){
  const [field,pick]=useState(model.fields[0]?.code||''),[page,turn]=useState(1),[tick,bump]=useState(0);
  const [busy,wait]=useState(false),[error,fail]=useState(''), key=useRef(null);
  const root='/quality/'+encodeURIComponent(model.code)+'/runs';
  const write=['ADMIN','STEWARD'].includes(actor.role),history=useQuery(root+'?page='+page,tick);
  async function start(){
    if(busy||!field)return;
    wait(true);fail('');key.current??=crypto.randomUUID();
    try{
      const r=await api(root,{method:'POST',body:{field,modelVersion:model.version,requestKey:key.current}});
      key.current=null;turn(1);bump(n=>n+1);onRun(r.id);
    }catch(e){fail(e.message);}finally{wait(false);}
  }
  return <><Heading title="数据质量检查" actions={<Refresh loading={history.loading} onClick={()=>bump(n=>n+1)}/>}/>
    <Failure error={error||history.error}/>
    {write&&<div className="filters"><Pick label="检查字段" value={field} disabled={busy} placeholder="选择字段"
      options={model.fields.map(f=>({value:f.code,label:f.title+' · '+f.code}))} onChange={v=>{pick(v);key.current=null;}}/>
      <Button type="primary" disabled={!field||busy} loading={busy} onClick={start}>新建完整性检查</Button></div>}
    <Grid items={history.data?.items} loading={history.loading} empty="本域暂无字段完整性检查">
      <Table.Column title="检查字段" cell={(_,i,r)=><Button text type="primary" onClick={()=>onRun(r.id)}>{r.fieldTitle} · V{r.modelVersion}</Button>}/>
      <Table.Column title="状态" dataIndex="state" cell={v=>states[v]}/>
      <Table.Column title="已检查" dataIndex="examined"/><Table.Column title="缺值" dataIndex="missing"/>
      <Table.Column title="完整率" cell={(_,i,r)=>r.state==='FINISHED'?ratio(r):'—'}/>
      <Table.Column title="发起人" dataIndex="owner"/><Table.Column title="开始时间" dataIndex="startedAt" cell={date}/>
    </Grid><Pager data={history.data} onPage={turn}/>
    {runId&&<RunDetail key={runId} path={root+'/'+encodeURIComponent(runId)} model={model} actor={actor} write={write} onMaster={onMaster} onChange={onChange} batchId={batchId} onBatch={onBatch}
      onUpdated={()=>bump(n=>n+1)}
      onClose={()=>{onRun(null);bump(n=>n+1);}}/>}
  </>;
}

function RunDetail({path,model,actor,write,onClose,onMaster,onChange,onUpdated,batchId,onBatch}){
  const [tick,bump]=useState(0),[page,turn]=useState(1),[working,setWorking]=useState(false);
  const [progress,setProgress]=useState(null),[error,fail]=useState(''),[confirm,setConfirm]=useState(false);
  const [repair,setRepair]=useState(null);
  const [history,showHistory]=useState(null);
  const [selected,choose]=useState([]),[editing,group]=useState(null),[past,browse]=useState(false);
  const processing=useRef(false),stop=useRef(false),alive=useRef(true);
  useEffect(()=>{alive.current=true;return()=>{stop.current=true;alive.current=false;};},[]);
  const query=useQuery(path,tick),result=useQuery(path+'/gaps?page='+page,tick),run=progress||query.data;
  const eligible=(result.data?.items||[]).filter(r=>r.repairable),chosen=eligible.filter(r=>selected.includes(r.code));
  async function scan(){
    if(processing.current||!run)return;
    processing.current=true;stop.current=false;setWorking(true);fail('');
    let current=run;
    try{
      while(current.state==='RUNNING' && !stop.current){
        current=await api(path+'/step',{method:'POST',body:{after:current.after}});
        if(alive.current)setProgress(current);
      }
    }catch(e){if(alive.current)fail(e.message);}
    finally{processing.current=false;if(alive.current){setWorking(false);setProgress(null);bump(n=>n+1);onUpdated();}}
  }
  async function cancel(){
    if(processing.current)return;
    setConfirm(false);setWorking(true);processing.current=true;fail('');
    try{await api(path+'/cancel',{method:'POST'});}
    catch(e){if(alive.current)fail(e.message);}
    finally{processing.current=false;if(alive.current){setWorking(false);bump(n=>n+1);onUpdated();}}
  }
  return <Dialog visible title={run?'完整性检查 · '+run.fieldTitle:'完整性检查'} style={{width:890}} className="editor" footer={false} onClose={onClose}>
    <Failure error={error||query.error||result.error}/>
    {run&&<><p>{states[run.state]}　模型 V{run.modelVersion}　发布水位 {run.cutoff}　已检查 {run.examined} 条　缺值 {run.missing} 条</p>
      <p>{run.required?'模型要求此字段必填。':'此字段为可选项，缺值供补录核对，不阻止业务发布。'}</p>
      <div className="actions">
        {model.fields.some(f=>f.code===run.field)&&<Button onClick={()=>{location.hash='masters?'+new URLSearchParams({domain:model.code,missing:run.field});}}>查询当前缺值档案</Button>}
        {write&&run.state==='RUNNING'&&!working&&<Button type="primary" onClick={scan}>{run.after?'继续扫描':'开始扫描'}</Button>}
        {working&&<Button onClick={()=>{stop.current=true;}}>本段完成后暂停</Button>}
        {!working&&run.state==='RUNNING'&&(actor.role==='ADMIN'||run.owner===actor.username)&&
          <Button onClick={()=>setConfirm(true)}>终止检查</Button>}
        {!working&&<Button onClick={()=>{choose([]);bump(n=>n+1);}}>刷新结果</Button>}
        {write&&<Button onClick={()=>browse(true)}>补录批次</Button>}
        {write&&run.state!=='CANCELLED'&&!working&&<Button disabled={!chosen.length} onClick={()=>group(chosen)}>批量补录{chosen.length?'（'+chosen.length+'）':''}</Button>}
      </div>
      <Grid items={result.data?.items} loading={result.loading} primaryKey="code" compact
        empty={run.state==='FINISHED'?'未发现缺值档案':'已扫描部分暂无缺值档案'}>
        {write&&run.state!=='CANCELLED'&&<Table.Column width={45} title={<Checkbox aria-label="选择本页可补录档案" disabled={!eligible.length||working}
          checked={!!eligible.length&&chosen.length===eligible.length} indeterminate={chosen.length>0&&chosen.length<eligible.length}
          onChange={yes=>choose(yes?eligible.map(r=>r.code):[])}/>}
          cell={(_,i,r)=><Checkbox aria-label={'选择 '+r.code} checked={r.repairable&&selected.includes(r.code)} disabled={!r.repairable||working}
            onChange={yes=>choose(v=>yes?[...v,r.code]:v.filter(c=>c!==r.code))}/>}/>}
        <Table.Column title="档案编码" dataIndex="code"/><Table.Column title="检查时名称" dataIndex="name"/>
        <Table.Column title="检查时版本" dataIndex="revision"/><Table.Column title="现行版本" dataIndex="currentRevision"/>
        <Table.Column title="当前状态" dataIndex="currentStatus" cell={v=>gaps[v]||v}/>
        <Table.Column title="补录申请" cell={(_,i,r)=>r.changeId?<Button text type="primary" title={r.handler} onClick={()=>onChange(r.changeId)}><Status value={r.changeState}/></Button>:r.changeState?'明细受限':'—'}/>
        <Table.Column title="操作" cell={(_,i,r)=><div className="actions"><Button text type="primary" onClick={()=>onMaster(r.code)}>档案</Button>
          {r.attempts>0&&<Button text type="primary" onClick={()=>showHistory(r.code)}>办理记录</Button>}
          {write&&r.repairable&&
            model.fields.some(f=>f.code===run.field)&&<Button text type="primary" onClick={()=>setRepair(r)}>发起补录</Button>}</div>}/>
      </Grid><Pager data={result.data} onPage={p=>{choose([]);turn(p);}}/></>}
    {editing&&<BatchEditor path={path} rows={editing} field={model.fields.find(f=>f.code===run.field)} modelVersion={model.version} onClose={()=>group(null)}
      onCreated={id=>{group(null);choose([]);bump(n=>n+1);onBatch(id);}}/>}
    {past&&write&&<BatchHistory path={path} onClose={()=>browse(false)} onOpen={id=>{browse(false);onBatch(id);}}/>}
    {batchId&&write&&<BatchDetail path={path} id={batchId} onChange={onChange} onClose={()=>onBatch(null)}/>}
    {repair&&<RepairForm row={repair} field={model.fields.find(f=>f.code===run.field)} path={path} modelVersion={model.version}
      onClose={()=>setRepair(null)} onCreated={id=>{setRepair(null);onChange(id);}}/>}
    {history&&<RepairHistory path={path} code={history} onClose={()=>showHistory(null)} onChange={onChange}/>}
    {confirm&&<Dialog visible title="终止这次检查？" onOk={cancel} onCancel={()=>setConfirm(false)} onClose={()=>setConfirm(false)}>
      已扫描的明细保留，未扫描部分不计入结果。</Dialog>}
  </Dialog>;
}

function RepairHistory({path,code,onClose,onChange}){
  const [page,turn]=useState(1),list=useQuery(path+'/gaps/'+encodeURIComponent(code)+'/repairs?page='+page,0);
  return <Dialog visible title={'补录办理记录 · '+code} className="editor" footer={false} onClose={onClose}>
    <Failure error={list.error}/><Grid compact primaryKey="number" loading={list.loading} items={list.data?.items}>
      <Table.Column title="次序" dataIndex="number"/><Table.Column title="经办人" dataIndex="handler" cell={v=>v||'—'}/>
      <Table.Column title="状态" cell={(_,i,r)=>r.changeId?<Button text type="primary" onClick={()=>onChange(r.changeId)}><Status value={r.state}/></Button>:'明细受限'}/>
      <Table.Column title="最近办理" dataIndex="updatedAt" cell={date}/></Grid><Pager data={list.data} onPage={turn}/></Dialog>;
}

function RepairForm({row,field,path,modelVersion,onClose,onCreated}){
  const [value,setValue]=useState(''),[reason,setReason]=useState(''),[error,setError]=useState(''),[busy,wait]=useState(false);
  const pending=useRef(false),key=useRef(null);
  function edit(set,v){key.current=null;set(v);}
  async function save(){
    if(pending.current||!value.trim()||!reason.trim())return;
    pending.current=true;wait(true);setError('');key.current??=crypto.randomUUID();
    try{
      const result=await api(path+'/gaps/'+encodeURIComponent(row.code)+'/repair',{method:'POST',body:{value,reason,
        modelVersion,revision:row.currentRevision,requestKey:key.current}});
      onCreated(result.id);
    }catch(e){setError(e.message);}finally{pending.current=false;wait(false);}
  }
  return <Dialog visible title={'补录 · '+row.code} className="editor" onClose={busy?()=>{}:onClose}
    onCancel={onClose} onOk={save} okProps={{children:'创建修订单',loading:busy,disabled:busy||!value.trim()||!reason.trim()}} cancelProps={{disabled:busy}}>
    <Failure error={error}/><div className="form-grid"><label>{field.title} *
      <RepairValue field={field} label={field.title} value={value} onChange={v=>edit(setValue,v)} disabled={busy}/></label>
      <label>修订原因 *<Input.TextArea aria-label="修订原因" value={reason} onChange={v=>edit(setReason,v)} disabled={busy} maxLength={500}/></label></div>
  </Dialog>;
}
