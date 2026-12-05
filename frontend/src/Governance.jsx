// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import React, { useEffect,useState } from 'react';
import {decimalRange} from './modelRules.mjs';
import {compareFields} from './mergeFields.mjs';
import {VersionCompare} from './VersionCompare.jsx';
import {FieldHistory} from './FieldHistory.jsx';
import {RelationPaths} from './RelationPaths.jsx';
import {FieldFilters} from './FieldFilters.jsx';
import {CatalogViews} from './CatalogViews.jsx';
import {filterOps} from './fieldFilters.mjs';
import {SourceLookup} from './SourceLookup.jsx';
import {DuplicateQueue} from './DuplicateQueue.jsx';
import {Hierarchy} from './Hierarchy.jsx';
import {UnmergeRequest,RecoveryValues} from './UnmergeRequest.jsx';
import {proposalDiff} from './proposalDiff.mjs';
import {worklistOptions,worklistStates,needsDecisionNote} from './worklist.mjs';
import { Button, Checkbox, DatePicker, Dialog, Drawer, Input, Loading, Message, Table } from '@alifd/next';
import { api, auditLabels, date, Failure, Grid, Heading, operations, Pager, Pick, Refresh, states, Status, useQuery } from './client.jsx';

const blank = domain => ({ domain, code:'', operation:'CREATE', values:{}, baseRevision:0, reason:'' });
const options = values => [{value:'',label:'全部状态'}, ...values.map(value => ({value,label:states[value][0]}))];
const labels = model => ({NAME:'名称', ...Object.fromEntries(model.fields.map(field => [field.code, field.title]))});
const masterPath = (domain, code) => '/masters/' + encodeURIComponent(domain) + '/' + encodeURIComponent(code);
const RecordLink = ({children,onClick}) => <Button className="record-link" text type="primary" onClick={onClick}>{children}</Button>;

/** 主数据目录只查询已发布记录；所有写操作仍进入申请。 */
export function Masters({ mode, model, models, actor, onChanges, initialRecord, initialMissing, onConsumeMissing, onCloseMaster, onMaster, branch, onBranch }) {
  const [query, setQuery] = useState(''), [q, search] = useState(''), [status, setStatus] = useState('ACTIVE');
  const [page, setPage] = useState(1), [refresh, bump] = useState(0);
  const [detail, show] = useState(null), [editor, edit] = useState(null);
  const [filters,setFilters]=useState(()=>model.fields.some(f=>f.code===initialMissing)?[{field:initialMissing,op:'EMPTY'}]:[]);
  const [filtering,configure]=useState(false);
  const [viewing,manageViews]=useState(false);
  const body=filters.length?{domain:model.code,q,status,page,filters}:undefined;
  const result = useQuery(mode==='masters'&&branch==null?(body?'/masters/search':'/masters?' + new URLSearchParams({domain:model.code,q,status,page})):null, refresh,body);
  useEffect(()=>{if(initialMissing&&model.fields.some(f=>f.code===initialMissing)){
    setFilters([{field:initialMissing,op:'EMPTY'}]);setPage(1);
  }},[initialMissing,model]);
  function applyFilters(next){setFilters(next);setPage(1);configure(false);if(initialMissing)onConsumeMissing();}
  const hierarchical=model.fields.some(f=>f.referenceDomain===model.code);
  const writable = ['ADMIN','STEWARD'].includes(actor.role);
  const selected = initialRecord || detail;
  const [lookup,setLookup]=useState(false);
  const [duplicates,setDuplicates]=useState(false);
  function propose(master, operation, candidate) {
    show(null);
    if(initialRecord)onCloseMaster();
    edit({ domain:model.code, code:master.code, operation, values:master.values, baseRevision:master.revision,
      mergeCode:candidate?.code??null, mergeRevision:candidate?.revision??null, reason:'' });
  }
  if(mode==='lookup')return <SourceLookup standalone model={model} onOpen={code=>onMaster(code,model.code)}/>;
  if(mode==='masters'&&branch!=null)return <><Hierarchy key={branch} model={model} parent={branch}
    onExit={()=>onBranch(null)} onLevel={onBranch} onMaster={code=>onMaster(code,model.code)}
    onCreate={writable?(field,parent)=>edit({...blank(model.code),values:parent?{[field]:parent}:{}}):null}/>
    {editor&&<Editor model={model} models={models} initial={editor} onClose={()=>edit(null)} onSaved={row=>onChanges(row.id)}/>}</>;
  if(mode==='duplicates')return <><DuplicateQueue standalone model={model} writable={writable}
    onOpen={code=>onMaster(code,model.code)} onMerge={(target,source)=>propose(target,'MERGE',source)}/>
    {editor&&<Editor model={model} models={models} initial={editor} onClose={()=>edit(null)} onSaved={row=>onChanges(row.id)}/>}</>;
  return <>
    <Heading title="主数据目录" actions={writable && <Button type="primary" onClick={() => edit(blank(model.code))}>新建申请</Button>}/>
    <form className="filters" onSubmit={e => {e.preventDefault(); search(query); setPage(1);}}>
      <Input aria-label="记录编码或名称" placeholder="记录编码或名称" maxLength={200} value={query} onChange={setQuery}/>
      <Pick label="记录状态" value={status} options={options(['ACTIVE','RETIRED','MERGED'])} onChange={v=>{setStatus(v);setPage(1);}}/>
      <Button type="primary" htmlType="submit">查询</Button>
      {model.fields.length>0&&<Button htmlType="button" onClick={()=>configure(true)}>属性筛选{filters.length?' ('+filters.length+')':''}</Button>}
      <Button htmlType="button" onClick={()=>manageViews(true)}>我的视图</Button>
      <Button htmlType="button" onClick={()=>setLookup(true)}>按来源编码查找</Button>
      {hierarchical&&<Button htmlType="button" onClick={()=>onBranch('')}>层级浏览</Button>}
      <Button htmlType="button" onClick={()=>setDuplicates(true)}>重复候选</Button><span className="grow"/>
      <Refresh loading={result.loading} onClick={()=>bump(refresh+1)}/>
    </form>
    {filtering&&<FieldFilters fields={model.fields} applied={filters} onApply={applyFilters} onClose={()=>configure(false)}/>}
    {viewing&&<CatalogViews model={model} criteria={{q,status,filters}} onClose={()=>manageViews(false)}
      onApply={c=>{setQuery(c.q);search(c.q);setStatus(c.status);applyFilters(c.filters);manageViews(false);}}/>}
    {filters.length>0&&<div className="filters">{filters.map(r=><span key={r.field}>{labels(model)[r.field]}：{filterOps[r.op]} {r.value}{r.upper?' 至 '+r.upper:''}</span>)}
      <Button text type="primary" onClick={()=>applyFilters([])}>清除属性筛选</Button></div>}
    <Failure error={result.error}/>
    <Grid items={result.data?.items} loading={result.loading}>
      <Table.Column title="编码" dataIndex="code" width={140} cell={(_,i,row)=><RecordLink onClick={()=>show(row.code)}>{row.code}</RecordLink>}/>
      <Table.Column title="名称" dataIndex="name"/>
      {filters.map(r=><Table.Column key={r.field} title={labels(model)[r.field]} width={150} cell={(_,i,row)=>row.values[r.field]||'—'}/>)}
      <Table.Column title="状态" dataIndex="status" width={96} cell={v=><Status value={v}/>}/>
      <Table.Column title="版本" dataIndex="revision" width={70}/>
      <Table.Column title="更新时间" dataIndex="updatedAt" width={170} cell={date}/>
      <Table.Column title="操作" width={82} cell={(_,i,row)=><Button text type="primary" onClick={()=>show(row.code)}>详情</Button>}/>
    </Grid>
    <Pager data={result.data} onPage={setPage}/>
    {duplicates && <DuplicateQueue key={model.code} model={model} writable={writable} onClose={()=>setDuplicates(false)}
      onOpen={code=>{setDuplicates(false);onMaster(code,model.code);}}
      onMerge={(target,source)=>{setDuplicates(false);propose(target,'MERGE',source);}}/>}
    {lookup && <SourceLookup model={model} onClose={()=>setLookup(false)} onOpen={code=>{setLookup(false);onMaster(code,model.code);}}/>}
    {selected && <MasterDetail key={selected} model={model} models={models} code={selected} onClose={()=>{show(null);if(initialRecord)onCloseMaster();}}
      onBranch={hierarchical?code=>{show(null);onBranch(code);}:null}
      onPropose={writable ? propose : null} onMaster={(code,domain)=>{show(null);onMaster(code,domain);}}
      onChange={actor.role!=='READER'?onChanges:null}/>}
    {editor && <Editor model={model} models={models} initial={editor} onClose={()=>edit(null)} onSaved={row=>{edit(null);onChanges(row.id);}}/>}
  </>;
}

function DetailList({items}) {
  return <dl className="detail-list">{items.map(([label,value],i)=><React.Fragment key={i}><dt>{label}</dt><dd>{value ?? '—'}</dd></React.Fragment>)}</dl>;
}

function MasterDetail({model,models,code,onClose,onPropose,onMaster,onChange,onBranch}) {
  const result = useQuery(masterPath(model.code,code)+'?sourcePreview=false&versionPreview=false', 0);
  const row = result.data?.master;
  const [versionNo, select] = useState(null),[cursors,setCursors]=useState([null]);
  const root=masterPath(model.code,code)+'/versions';
  const historic=useQuery(versionNo?root+'/'+versionNo:null,0),version=historic.data?.snapshot;
  const before=cursors.at(-1);
  const history=useQuery(row?root+'?at='+row.revision+(before?'&before='+before:''):null,0);
  const [comparing, setComparing] = useState(false);
  const [fieldAt,traceField]=useState(null);
  const [showPaths,paths]=useState(false);
  const [undo,setUndo]=useState(false);
  const [usagePage,setUsagePage]=useState(1);
  const [sourcePage,setSourcePage]=useState(1);
  const keys=useQuery(row?masterPath(model.code,code)+'/source-keys?page='+sourcePage:null,0);
  const usage=useQuery(row?masterPath(model.code,code)+'/usages?page='+usagePage:null,0);
  const attrItems=(values,definition=model)=>Object.entries(labels(definition)).map(([key,label])=>{
    const value=values[key];
    const field=definition.fields.find(item=>item.code===key);
    const domain=field?.referenceDomain;
    return [label,value&&domain&&models.some(item=>item.code===domain) ?
      <RecordLink onClick={()=>onMaster(value,domain)}>{value}</RecordLink>:value];
  });
  return <Drawer visible title={row?.name || code} width="min(760px, 100vw)" onClose={onClose} shouldLockScroll>
    <Failure error={result.error}/>
    {result.loading && <Loading visible>正在读取记录…</Loading>}
    {row && <>
      <DetailList items={ [['编码',row.code],['状态',<Status value={row.status}/>],['当前版本',row.revision],
        ...(row.mergedInto ? [['合并至',<RecordLink onClick={()=>onMaster(row.mergedInto)}>{row.mergedInto}</RecordLink>]] : []),
        ...attrItems(row.values)] }/>
      {onPropose && row.status==='MERGED' && <Button onClick={()=>setUndo(true)}>申请撤销合并</Button>}
      {onBranch && row.status==='ACTIVE' && <Button onClick={()=>onBranch(row.code)}>定位层级</Button>}
      {undo && <UnmergeRequest model={model} path={masterPath(model.code,code)+'/unmerge'} onClose={()=>setUndo(false)} onSaved={onChange}/>}
      {onPropose && row.status==='ACTIVE' && <div className="actions section">
        <Button type="primary" onClick={()=>onPropose(row,'UPDATE')}>申请修订</Button>
        <Button onClick={()=>onPropose(row,'MERGE')}>申请合并</Button>
        <Button warning onClick={()=>onPropose(row,'RETIRE')}>申请停用</Button>
      </div>}
      {!!result.data.matchCandidates?.length && <section className="section"><h2>名称匹配候选</h2>
        <p className="hint">最多显示 20 条；确认同一实体前请核对登记资料。</p>
        <Grid compact items={result.data.matchCandidates} primaryKey="code">
          <Table.Column title="匹配依据" cell={(_,i,item)=>item.basis||'名称一致'}/>
          <Table.Column title="编码" dataIndex="code" cell={v=><RecordLink onClick={()=>onMaster(v)}>{v}</RecordLink>}/>
          <Table.Column title="名称" dataIndex="name"/>
          {onPropose && <Table.Column title="操作" cell={(_,i,candidate)=><Button text type="primary"
            onClick={()=>onPropose(row,'MERGE',candidate)}>对比并申请合并</Button>}/>}
        </Grid>
      </section>}
      <section className="section"><h2>来源映射</h2>
        <Failure error={keys.error}/>
        <Grid items={keys.data?.items} loading={keys.loading} primaryKey={item=>item.source + '/' + item.externalCode}>
          <Table.Column title="来源系统" dataIndex="source"/>
          <Table.Column title="外部编码" dataIndex="externalCode"/>
        </Grid>
        <Pager data={keys.data} onPage={setSourcePage}/>
      </section>
      <section className="section"><div className="filters"><h2>被引用记录</h2><span className="grow"/>
        {row.status==='ACTIVE'&&<Button onClick={()=>paths(true)}>引用路径</Button>}</div>
        <Failure error={usage.error}/>
        <Grid compact items={usage.data?.items} loading={usage.loading} empty="当前权限范围内暂无生效引用"
          primaryKey={item=>[item.domain,item.code,item.fieldCode].join('/')}>
          <Table.Column title="数据域" dataIndex="domainTitle" width={90}/>
          <Table.Column title="编码" dataIndex="code" width={155} cell={(value,i,item)=>
            <RecordLink onClick={()=>onMaster(value,item.domain)}>{value}</RecordLink>}/>
          <Table.Column title="记录名称" dataIndex="name"/>
          <Table.Column title="引用字段" dataIndex="fieldCode" cell={(value,i,item)=>
            models.find(it=>it.code===item.domain)?.fields.find(it=>it.code===value)?.title || value}/>
        </Grid>
        <Pager data={usage.data} onPage={setUsagePage}/>
      </section>
      <section className="section"><div className="filters"><h2>发布版本</h2><span className="grow"/>
        <Button onClick={()=>traceField(row.revision)}>字段沿革</Button>
        {row.revision > 1 && <Button onClick={()=>setComparing({from:row.revision-1,to:row.revision})}>对比版本</Button>}</div>
        <Failure error={history.error}/>
        <Grid items={history.data?.items} loading={history.loading} primaryKey="revision">
          <Table.Column title="版本" dataIndex="revision"/>
          <Table.Column title="发布操作" dataIndex="operation" cell={v=>operations[v]||v}/>
          <Table.Column title="状态" dataIndex="status" cell={v=><Status value={v}/>}/>
          <Table.Column title="发布时间" dataIndex="createdAt" cell={date}/>
          <Table.Column title="操作" cell={(_,i,item)=><Button text type="primary" onClick={()=>select(item.revision)}>查看</Button>}/>
        </Grid>
        {(cursors.length>1||history.data?.nextBefore)&&<div className="pager"><span>第 {cursors.length} 页 · 截至 V{row.revision}</span>
          <Button disabled={cursors.length===1||history.loading} onClick={()=>setCursors(cursors.slice(0,-1))}>上一页</Button>
          <Button disabled={!history.data?.nextBefore||history.loading} onClick={()=>setCursors([...cursors,history.data.nextBefore])}>更早版本</Button></div>}
      </section>
    </>}
    {comparing && row && <VersionCompare path={masterPath(model.code,code)} code={code} fields={model.fields}
      latest={row.revision} initialPair={comparing} onClose={()=>{setComparing(false);if(comparing.resume)select(comparing.resume);}}/>}
    {versionNo && <Dialog visible title={'版本 ' + versionNo} footer={false} onClose={()=>select(null)}>
      <Failure error={historic.error}/>{historic.loading&&<Loading visible>读取发布快照…</Loading>}
      {version&&<>
      <Button onClick={()=>traceField(version.revision)}>从本版本追溯字段</Button>
      {version.revision>1&&<Button onClick={()=>{setComparing({from:version.revision-1,to:version.revision,resume:version.revision});select(null);}}>与上一版对比</Button>}
      {version.revision<row.revision&&<Button onClick={()=>{setComparing({from:version.revision,to:row.revision,resume:version.revision});select(null);}}>与当前版对比</Button>}
      <DetailList items={ [['记录编码',row?.code],['当时状态',<Status value={version.status}/>],['发布时间',date(version.createdAt)],
        ...(version.mergedInto?[['当次合并至',<RecordLink onClick={()=>{select(null);onMaster(version.mergedInto);}}>{version.mergedInto}</RecordLink>]]:[]),
        ...(version.changeId?[['变更单号',version.changeId]]:[]),['模型版本',<a href={'#models?'+new URLSearchParams({domain:model.code,version:version.modelVersion})}>V{version.modelVersion}</a>], ...attrItems(version.values,historic.data.model)] }/>
      {onChange && version.changeId && <Button text type="primary" onClick={()=>onChange(version.changeId)}>查看发布申请</Button>}</>}
    </Dialog>}
    {fieldAt!=null&&<FieldHistory key={code+'/'+fieldAt} model={model} code={code} at={fieldAt}
      onClose={()=>traceField(null)} onChange={onChange}/>}
    {showPaths&&<RelationPaths domain={model.code} code={code} models={models} onClose={()=>paths(false)}
      onOpen={record=>{paths(false);onMaster(record.code,record.domain);}}/>}
  </Drawer>;
}

function ReferencePicker({title,domain,exclude,onClose,onPick}) {
  const [input,setInput]=useState(''),[q,setQuery]=useState(''),[page,setPage]=useState(1);
  const result=useQuery('/masters?'+new URLSearchParams({domain,status:'ACTIVE',q,page}),0);
  return <Dialog visible title={title} className="editor" style={{width:640}} footer={false} onClose={onClose}>
    <form className="filters" onSubmit={event=>{event.preventDefault();event.stopPropagation();setQuery(input.trim());setPage(1);}}>
      <Input aria-label="关联编码或名称" placeholder="关联编码或名称" value={input} maxLength={200} onChange={setInput}/>
      <Button type="primary" htmlType="submit">查询关联记录</Button>
    </form>
    <Failure error={result.error}/>
    <Grid compact items={result.data?.items} loading={result.loading}>
      <Table.Column title="编码" dataIndex="code"/>
      <Table.Column title="名称" dataIndex="name"/>
      <Table.Column title="操作" width={85} cell={(_,i,row)=>
        <Button text type="primary" aria-label={'选择 '+row.code} disabled={row.code===exclude} onClick={()=>onPick(row.code)}>选择</Button>}/>
    </Grid>
    <Pager data={result.data} onPage={setPage}/>
  </Dialog>;
}

function Editor({model,models,initial,current,baseValues,onClose,onSaved}) {
  const [form,set] = useState(initial), [preview,setPreview] = useState(null), [error,setError] = useState('');
  const [busy,setBusy] = useState(false);
  const [picker,setPicker] = useState(null);
  const [replaceSource,setReplaceSource]=useState(false);
  const [pathCode,setPathCode]=useState(null);
  const [onlyDiff,setOnlyDiff]=useState(true);
  const merge = useQuery(form.operation === 'MERGE' && form.mergeCode && /^[A-Za-z0-9_.-]+$/.test(form.mergeCode)
    ? masterPath(model.code, form.mergeCode) : null, 0);
  const stagedMerge = merge.data?.master;
  const latest = useQuery(current && initial.baseRevision>0 ? masterPath(model.code,form.code)+'?sourcePreview=false&versionPreview=false' : null,0);
  const currentMaster = latest.data?.master;
  const stale = currentMaster && currentMaster.revision!==form.baseRevision;
  const staleMerge = stagedMerge && form.mergeRevision && stagedMerge.revision!==form.mergeRevision;
  const retained=currentMaster?.revision===form.baseRevision?currentMaster.values:(baseValues??initial.values);
  const activePair=stagedMerge?.status==='ACTIVE' && stagedMerge.code===form.mergeCode?.toUpperCase() && stagedMerge.code!==form.code;
  function setField(key,value) {set(old=>({...old,[key]:value}));setPreview(null);setError('');}
  async function action(save) {
    if (busy) return;
    setBusy(true);setError('');
    try {
      const body = {...form,modelVersion:model.version};
      if (form.operation === 'MERGE') {
        if (!stagedMerge || stagedMerge.code !== form.mergeCode.toUpperCase() || stagedMerge.status !== 'ACTIVE') throw Error('请填写另一条生效记录的编码');
        if (staleMerge) throw Error('被合并记录已更新，请核对后采用来源新版本');
        body.mergeRevision = stagedMerge.revision;
      }
      if (save) {
        const saved=await api(current ? '/changes/' + current.id + '?revision=' + current.revision : '/changes', {method:current?'PUT':'POST',body});
        Message.success('申请已保存');onSaved(saved);
      } else setPreview(await api('/changes/validate',{method:'POST',body}));
    } catch (e) {setError(e.message);}
    finally {setBusy(false);}
  }
  const fieldList = [{code:'NAME',title:'名称',type:'TEXT',required:true},...model.fields];
  const comparisons=activePair?compareFields(fieldList,retained,stagedMerge.values,form.values):[];
  function adopt(item,side){
    if(!activePair || staleMerge || stale || (item.required && !item[side]))return;
    set(old=>({...old,mergeRevision:stagedMerge.revision,values:{...old.values,[item.id]:item[side]}}));
    setPreview(null);setError('');
  }
  function choiceCell(side,caption){
    return (_,i,item)=><div className="cell-wrap">{item[side]||'（空）'}{' '}
      {item[side]!==item.proposed && (!item.required||item[side]) && <Button text type="primary" disabled={busy||!!stale||!!staleMerge}
        aria-label={item.title+'：采用'+caption} onClick={()=>adopt(item,side)}>采用{!item[side]?'空值':''}</Button>}</div>;
  }
  return <Dialog visible className="editor" style={{width:form.operation==='MERGE'?850:620}} title={operations[form.operation]+'申请'} footer={false}
    closeMode={busy?[]:['close','esc','mask']} onClose={onClose}>
    <form className="form-grid" onSubmit={e=>{e.preventDefault();action(true);}}>
      <Failure error={error}/>
      {stale && <Message type="warning" title={'原基础版本 '+form.baseRevision+' 已更新至 '+currentMaster.revision}>
        请与最新值核对后再保存申请。{currentMaster.status==='ACTIVE' &&
          <Button text type="primary" disabled={busy} onClick={()=>setField('baseRevision',currentMaster.revision)}>采用最新基础版本</Button>}
      </Message>}
      {stale && <DetailList items={Object.entries(labels(model)).map(([key,label])=>['当前 · '+label,currentMaster.values[key]])}/>}
      <label><span>记录编码 *</span><Input aria-label="记录编码" maxLength={64} value={form.code} disabled={busy||Boolean(current)||form.operation!=='CREATE'} onChange={v=>setField('code',v)}/></label>
      {form.operation==='MERGE' && <>
        <div className="form-line"><span>被合并记录编码 *</span><div className="reference-input">
          <Input aria-label="被合并记录编码" disabled={busy||!!form.mergeRevision} value={form.mergeCode || ''}
            onChange={v=>{set(old=>({...old,mergeCode:v,mergeRevision:null}));setPreview(null);setError('');}}/>
          <Button disabled={busy} onClick={()=>form.mergeRevision?setReplaceSource(true):setPicker({domain:model.code,merge:true,title:'选择被合并记录'})}>{form.mergeRevision?'更换':'选择'}</Button>
        </div></div>
        <p className="hint">合并后保留 {form.code}，来源映射转入此档案。</p>
        {staleMerge && <Message type="warning" title={stagedMerge.status==='ACTIVE'?'被合并记录已有新版本':'被合并记录已不再生效，请重新选择'}>
          {stagedMerge.status==='ACTIVE' && <Button text type="primary" disabled={busy} onClick={()=>setField('mergeRevision',stagedMerge.revision)}>采用来源新版本</Button>}
        </Message>}
        <Failure error={merge.error}/>
        {activePair && <section className="section"><div className="actions"><h2>合并取值</h2>
          <Button text type="primary" onClick={()=>setOnlyDiff(v=>!v)}>{onlyDiff?'显示全部字段':'仅看差异字段'}</Button></div>
          <Grid compact items={comparisons.filter(item=>!onlyDiff||item.retained!==item.incoming||item.proposed!==item.retained)}
            empty="无差异字段">
            <Table.Column title="字段" dataIndex="title"/>
            <Table.Column title={'保留方 · '+form.code} cell={choiceCell('retained','保留方值')}/>
            <Table.Column title={'被合并方 · '+stagedMerge.code} cell={choiceCell('incoming','被合并方值')}/>
            <Table.Column title="拟发布值" dataIndex="proposed" cell={v=><span className="cell-wrap">{v||'（空）'}</span>}/>
          </Grid>
        </section>}
      </>}
      {form.operation==='RETIRE' ? <p className="hint">停用保留历史；仍被生效记录引用时不能停用。</p> : fieldList.map(field=>{
        const label = field.title + (field.required?' *':'');
        const value = form.values[field.code] ?? '';
        const change = v=>setField('values',{...form.values,[field.code]:v});
        if (field.type==='REFERENCE') {
          const available=models.some(item=>item.code===field.referenceDomain);
          return <div className="form-line" key={field.code}><span>{label}</span><div className="reference-input">
            <Input aria-label={field.title} disabled={busy} value={value} maxLength={64} placeholder={'输入 '+field.referenceDomain+' 生效记录编码'} onChange={change}/>
            {available && <Button aria-label={'选择'+field.title} disabled={busy}
              onClick={()=>setPicker({domain:field.referenceDomain,key:field.code,title:'选择'+field.title})}>选择</Button>}
          </div></div>;
        }
        return <label key={field.code}><span>{label}</span>{field.type==='CHOICE' ?
          <Pick label={field.title} disabled={busy} value={value} options={field.choices} onChange={change} hasClear/> :
          field.type==='DATE' ? <DatePicker dateInputAriaLabel={field.title} disabled={busy} value={value||null} format="YYYY-MM-DD"
            onChange={moment=>change(moment?.format('YYYY-MM-DD')||'')} hasClear/> :
          <span><Input aria-label={field.title} aria-describedby={decimalRange(field)?'range-'+field.code:undefined}
            disabled={busy} value={value} maxLength={200} onChange={change}/>
            {decimalRange(field) && <small id={'range-'+field.code} className="muted">允许范围：{decimalRange(field)}</small>}</span>}</label>;
      })}
      <label><span>申请原因 *</span><Input.TextArea aria-label="申请原因" disabled={busy} value={form.reason} maxLength={500} rows={2} onChange={v=>setField('reason',v)}/></label>
      {(form.operation==='RETIRE'||form.operation==='MERGE'&&activePair)&&<div><Button disabled={busy}
        onClick={()=>setPathCode(form.operation==='RETIRE'?form.code:stagedMerge.code)}>核对{form.operation==='RETIRE'?'停用':'被合并'}档案的引用</Button></div>}
      {preview && <section className="section"><h2>校验结果</h2>
        {preview.issues.length ? <ul>{preview.issues.map((item,i)=><li key={i}>{item.severity==='ERROR'?'错误':'提示'} · {item.message}</li>)}</ul> : <p>未发现质量问题。</p>}
        {!!preview.candidates.length && <p>名称匹配候选：{preview.candidates.map(item=>item.code+' '+item.name).join('；')}</p>}
      </section>}
      <div className="footer-actions"><Button onClick={onClose} disabled={busy}>取消</Button><Button onClick={()=>action(false)} disabled={busy||stale||staleMerge}>校验与查重</Button><Button type="primary" htmlType="submit" disabled={stale||staleMerge} loading={busy}>保存草稿</Button></div>
    </form>
    {pathCode&&<RelationPaths domain={model.code} code={pathCode} models={models} onClose={()=>setPathCode(null)}/>}
    {replaceSource && <Dialog visible title="更换被合并记录" okProps={{children:'重新选择'}} onClose={()=>setReplaceSource(false)}
      onCancel={()=>setReplaceSource(false)} onOk={()=>{setReplaceSource(false);
        set(old=>({...old,mergeCode:null,mergeRevision:null,values:{...retained}}));setPreview(null);setError('');
        setPicker({domain:model.code,merge:true,title:'选择被合并记录'});}}>
      当前选择和手工编辑的字段将恢复为保留方基准值，申请原因不变。
    </Dialog>}
    {picker && <ReferencePicker domain={picker.domain} title={picker.title}
      exclude={picker.domain===model.code ? form.code.trim().toUpperCase():null}
      onClose={()=>setPicker(null)} onPick={value=>{
        if (picker.merge) {
          set(old=>({...old,mergeCode:value,mergeRevision:null}));setPreview(null);setError('');
        } else {
          setField('values',{...form.values,[picker.key]:value});
        }
        setPicker(null);
      }}/>}
  </Dialog>;
}

export function Changes({model,models,actor,initialChange,onChange,onCloseChange,onBatch,onMaster,title,worklist,onWorklist}) {
  const [status,setStatus]=useState(''), [page,setPage]=useState(1);
  const [refresh,bump]=useState(0), [edit,setEdit]=useState(null);
  const [term,setTerm]=useState(''),[q,search]=useState('');
  const list=useQuery('/changes?'+new URLSearchParams({domain:model.code,status,page,q,worklist}),refresh);
  const detail=useQuery(initialChange?'/changes/'+encodeURIComponent(initialChange):null,refresh);
  const saved=()=>{setEdit(null);bump(v=>v+1);};
  return <>
    <Heading title={title} actions={worklist!=='REVIEW' && ['ADMIN','STEWARD'].includes(actor.role) && <Button type="primary" onClick={()=>setEdit({initial:blank(model.code)})}>新建申请</Button>}/>
    <form className="filters" onSubmit={e=>{e.preventDefault();search(term.trim());setPage(1);}}>
      <Pick label="工作清单" value={worklist} options={worklistOptions(actor.role)}
        onChange={onWorklist}/>
      <Input value={term} onChange={setTerm} aria-label="申请单号或记录编码" placeholder="申请单号或记录编码" maxLength={200}/>
      {worklist!=='REVIEW' && <Pick label="申请状态" value={status} options={options(worklistStates(actor.role,worklist))}
        onChange={v=>{setStatus(v);setPage(1);}}/>}
      <Button type="primary" htmlType="submit">查询</Button>
      <Button htmlType="button" onClick={()=>{setTerm('');search('');setStatus('');setPage(1);}}>重置</Button>
      <span className="grow"/><Refresh loading={list.loading} onClick={()=>bump(v=>v+1)}/>
    </form>
    <Failure error={list.error}/>
    <Grid items={list.data?.items} loading={list.loading} empty={worklist==='REVIEW'?'没有符合条件的待审核申请':worklist==='PREPARE'?'没有符合条件的待提交申请':'暂无记录'}>
      <Table.Column title="记录编码" dataIndex="code" cell={(_,i,row)=><RecordLink onClick={()=>onChange(row.id)}>{row.code}</RecordLink>}/>
      <Table.Column title="类型" dataIndex="operation" cell={v=>operations[v]} width={90}/>
      <Table.Column title="状态" dataIndex="status" cell={v=><Status value={v}/>} width={100}/>
      <Table.Column title="申请人" dataIndex="owner" width={145}/>
      <Table.Column title="更新时间" dataIndex="updatedAt" cell={date} width={175}/>
      <Table.Column title="操作" width={90} cell={(_,i,row)=><Button text type="primary" onClick={()=>onChange(row.id)}>详情</Button>}/>
    </Grid>
    <Pager data={list.data} onPage={setPage}/>
    {initialChange && !edit && (detail.data?.change.domain===model.code ?
      <ChangeDetail key={detail.data.change.id+'/'+detail.data.change.revision} model={detail.data.model} data={detail.data} actor={actor}
        onClose={onCloseChange} onDone={saved} onMaster={onMaster} onBatch={onBatch}
        onEdit={initial=>setEdit({initial,current:detail.data.change,baseValues:detail.data.base})}/> :
      <Drawer visible title="变更申请" width="min(760px, 100vw)" onClose={onCloseChange} shouldLockScroll>
        {detail.loading?<Loading visible>正在读取申请…</Loading>:<Failure error={detail.error||'申请不属于当前数据域'}/>}
      </Drawer>)}
    {edit && <Editor model={model} models={models} {...edit} onClose={()=>setEdit(null)} onSaved={row=>{saved();onChange(row.id);}}/>}
  </>;
}

function ChangeDetail({model,data,actor,onClose,onDone,onEdit,onBatch,onMaster}) {
  const row=data.change;
  const linking=row.operation==='LINK_SOURCE';
  const [action,choose]=useState(null), [note,setNote]=useState(''), [busy,wait]=useState(false), [error,fail]=useState('');
  const proposal={domain:row.domain,code:row.code,operation:row.operation,values:row.values,baseRevision:row.baseRevision,
    mergeCode:row.mergeCode,mergeRevision:row.mergeRevision,reason:row.reason};
  const [quality,setQuality]=useState(null);
  const [onlyDiff,setOnlyDiff]=useState(true),[checkError,setCheckError]=useState('');
  const writable=actor.role==='ADMIN'||actor.role==='STEWARD'&&actor.username===row.owner;
  const reviewing=['ADMIN','REVIEWER'].includes(actor.role)&&row.status==='SUBMITTED'&&actor.username!==row.owner&&actor.username!==row.reviewer;
  const editable=writable&&['DRAFT','REJECTED'].includes(row.status);
  const pending=['DRAFT','SUBMITTED','REJECTED'].includes(row.status);
  const stale=pending && row.baseRevision>0 && data.current.revision!==row.baseRevision;
  const staleSource=pending && row.operation==='MERGE' &&
    (data.mergeCurrent?.status!=='ACTIVE' || data.mergeCurrent.revision!==row.mergeRevision);
  const occupied=pending && row.operation==='CREATE' && Boolean(data.current?.code);
  const blocked=stale||staleSource||occupied||checkError||Boolean(quality?.issues?.some(issue=>issue.severity==='ERROR'));
  const comparison=linking?[]:proposalDiff(labels(model),data,stale,staleSource);
  const changed=comparison.filter(item=>item.changes);
  const display=v=>v===''?'—':v;
  const noteRequired=needsDecisionNote(action,linking,Boolean(quality?.candidates?.length));
  function closeDecision(){if(!busy){choose(null);setNote('');fail('');}}
  async function execute() {
    if (busy || (noteRequired && !note.trim())) return;
    wait(true);fail('');
    try {
      await api('/changes/'+row.id+'/'+action,{method:'POST',body:{revision:row.revision,note}});
      Message.success({submit:'已提交审核',approve:'已发布',reject:'已退回',cancel:'已撤销'}[action]);onDone();
    } catch(e){fail(e.message);}
    finally{wait(false);}
  }
  async function verify() {
    wait(true);fail('');setQuality(null);
    try {setQuality(await api('/changes/'+row.id+'/check?revision='+row.revision));setCheckError('');}
    catch(e){setCheckError(e.message);}
    finally{wait(false);}
  }
  return <Drawer visible title={operations[row.operation]+'申请 · '+row.code} width="min(760px, 100vw)"
    closeMode={busy?[]:['close','esc','mask']} onClose={onClose} shouldLockScroll>
    <DetailList items={ [['状态',<Status value={row.status}/>],['单号',row.id],['申请人',row.owner],['基础版本',row.baseRevision || '新记录'],
      ['模型版本',<a href={'#models?'+new URLSearchParams({domain:row.domain,version:row.modelVersion})}>V{row.modelVersion}</a>],['申请原因',row.reason],...(row.mergeCode?[['被合并记录',row.mergeCode+' · 版本 '+row.mergeRevision]]:[]),...(row.note?[['最近办理意见',row.note]]:[])] }/>
    {data.qualityOrigin&&<p>质量检查：<a href={'#quality?'+new URLSearchParams({domain:row.domain,run:data.qualityOrigin.run})}>
      {data.qualityOrigin.title} · 检查时档案版本 {data.qualityOrigin.revision}</a></p>}
    {data.qualityBatch&&<p><a href={'#quality?'+new URLSearchParams({domain:row.domain,run:data.qualityOrigin.run,batch:data.qualityBatch})}>查看同批补录单</a></p>}
    {data.choiceEvidence?.length>0&&<section className="section"><h2>入库时的字典转换</h2>
      <Grid compact items={data.choiceEvidence} primaryKey="field"><Table.Column title="字段" dataIndex="field"/>
        <Table.Column title="来源报值" dataIndex="raw"/><Table.Column title="转换值" dataIndex="standard"/>
        <Table.Column title="规则版本" dataIndex="ruleVersion" cell={v=>'V'+v}/></Grid></section>}
    {stale && <Message type="warning" className="notice" title={'当前记录已是版本 '+(data.current.revision||'—')
      +(row.operation==='UNMERGE'?'，原恢复快照不能覆盖后续修订。':linking||data.authorityDecisions?.length?'，请撤销并重新导入核对。':'，需要基于最新版本重新校验。')}/>}
    {staleSource && <Message type="warning" className="notice" title={'被合并记录 '+row.mergeCode+
      (data.mergeCurrent?.status==='ACTIVE'?' 已由版本 '+row.mergeRevision+' 更新至 '+data.mergeCurrent.revision:' 已不再生效')}>
      {row.status==='SUBMITTED'?'请退回申请，由经办人重新核对。':'请编辑草稿，重新核对被合并记录。'}
    </Message>}
    {occupied && <Message type="warning" className="notice" title="该编码已由其他申请发布，本申请不能再新增。"/>}
    {row.operation==='UNMERGE'?<section className="section"><h2>撤销合并依据</h2>
      <p>原合并单：{data.originalMerge}；归还给 {row.mergeCode} 的来源映射：{data.movedKeys} 条。</p>
      <RecoveryValues model={data.model} kept={row.code} restored={row.mergeCode} left={row.values} right={data.restoredValues||{}}/>
    </section>:linking ? <section className="section"><h2>来源身份核对</h2>
      <Message type="notice" className="notice" title="仅增加外部编码映射，黄金属性保持不变。"/>
      <Grid compact items={Object.entries(data.sourceEvidence||{}).filter(([,value])=>value)
        .map(([key,value])=>({id:key,title:labels(model)[key]||key,golden:data.base[key]||'—',incoming:value}))}>
        <Table.Column title="核对字段" dataIndex="title"/><Table.Column title="黄金档案" dataIndex="golden"/>
        <Table.Column title="来源证据（不覆盖）" dataIndex="incoming"/>
      </Grid>
    </section> : <section className="section"><div className="filters"><h2>属性对比</h2><span className="grow"/>
      <Checkbox checked={onlyDiff} onChange={setOnlyDiff}>仅看差异（{changed.length}）</Checkbox></div>
      {row.operation==='RETIRE' && <p className="hint">申请停用档案，不删除字段值。</p>}
      {row.operation==='MERGE' && <p className="hint">申请将 {row.mergeCode} 并入 {row.code}。</p>}
      <Grid compact items={onlyDiff?changed:comparison} empty="没有字段差异">
        <Table.Column title="字段" dataIndex="title"/><Table.Column title="申请基准值" dataIndex="base" cell={display}/>
        {row.mergeCode && <Table.Column title="被合并方基准值" dataIndex="source" cell={display}/>}
        {staleSource && <Table.Column title="被合并方当前值" dataIndex="sourceNow" cell={display}/>}
        {stale && <Table.Column title="当前生效值" dataIndex="current" cell={display}/>}
        <Table.Column title="申请值" dataIndex="next" cell={display}/><Table.Column title="差异" dataIndex="changes" cell={v=>v||'未变'}/>
      </Grid>
    </section>}
    {!!data.authorityDecisions?.length && <section className="section"><h2>来源取值依据 · V{row.modelVersion}</h2>
      <Grid compact items={data.authorityDecisions} primaryKey="field">
        <Table.Column title="字段" dataIndex="title"/><Table.Column title="来源优先顺序" cell={(_,i,d)=>d.priority?.join(' → ')||d.authority}/>
        <Table.Column title="来源原值" cell={(_,i,d)=>d.supplied?(d.incoming||'（空值）'):'未提供'}/>
        <Table.Column title="申请取值" cell={(_,i,d)=>row.values[d.field]||'（空值）'}/>
        <Table.Column title="处理" cell={(_,i,d)=>({ACCEPT:'采信来源',KEEP_ABSENT:'未提供，保留基准值',KEEP_NON_AUTHORITY:'非权威来源，保留基准值',
          PRIMARY:'首选：'+d.winner,FALLBACK:'备选：'+d.winner,CARRIED:'沿用原取值依据',KEEP_BASELINE:'保留原基准',NO_SOURCE_VALUE:'无可用来源值'})[d.action]}/>
      </Grid>
      {data.authorityDecisions.some(d=>Object.keys(d.candidates||{}).length>0) && <><h3>候选值与批次</h3>
        <Grid compact primaryKey="id" items={data.authorityDecisions.flatMap(d=>(d.priority||[]).filter(s=>d.candidates?.[s]).map(s=>({
          id:d.field+':'+s,field:d.title,source:s,...d.candidates[s],used:s===d.winner?'采用':'备用'})))}>
          <Table.Column title="字段" dataIndex="field"/><Table.Column title="来源" dataIndex="source"/>
          <Table.Column title="来源报值" dataIndex="value"/><Table.Column title="外部编码" dataIndex="externalCode"/>
          <Table.Column title="批次号" dataIndex="batchKey"/><Table.Column title="结果" dataIndex="used"/>
        </Grid></>}</section>}
    {quality && <section className="section"><h2>{row.operation==='UNMERGE'?'恢复条件校验':linking?'来源关联校验':'校验与名称匹配候选'}</h2>
      {quality.issues.length ? <ul>{quality.issues.map((issue,i)=><li key={i}>{issue.message}</li>)}</ul> : <p>未发现质量问题。</p>}
      {quality.candidates.map(record=><p key={record.id}>{record.code} · {record.name}</p>)}
    </section>}
    {!action && <Failure error={error}/>}
    <Failure error={checkError}/>
    <div className="actions section">
      {checkError && <Button onClick={onDone} disabled={busy}>刷新申请</Button>}
      {(editable||reviewing) && <Button onClick={verify} loading={busy}>{row.operation==='UNMERGE'?'校验恢复条件':linking?'校验来源关联':'校验与查重'}</Button>}
      {editable && <>{!linking && row.operation!=='UNMERGE' && !data.authorityDecisions?.length && <Button disabled={busy} onClick={()=>onEdit(proposal)}>编辑草稿</Button>}
        <Button type="primary" disabled={busy||blocked} onClick={()=>{choose('submit');fail('');}}>提交审核</Button></>}
      {reviewing && <><Button type="primary" disabled={busy||blocked} onClick={()=>{choose('approve');fail('');}}>审核并发布</Button>
        <Button warning disabled={busy} onClick={()=>{choose('reject');fail('');}}>退回申请</Button></>}
      {(editable||writable&&row.status==='SUBMITTED') && <Button warning disabled={busy} onClick={()=>{choose('cancel');fail('');}}>撤销申请</Button>}
    </div>
    {!!data.sources.length && <section className="section"><h2>关联来源</h2>
      <Grid compact items={data.sources} primaryKey="batch_id">
        <Table.Column title="来源" dataIndex="source_code"/><Table.Column title="外部编码" dataIndex="external_code"/>
        <Table.Column title="导入批次" dataIndex="batch_key" cell={(value,i,source)=>['ADMIN','STEWARD'].includes(actor.role)?
          <Button text type="primary" onClick={()=>onBatch(source.batch_id)}>{value}</Button>:value}/>
      </Grid>
    </section>}
    {!!data.published.length && <section className="section"><h2>发布结果</h2>
      <Grid compact items={data.published} primaryKey="code">
        <Table.Column title="编码" dataIndex="code" cell={value=><RecordLink onClick={()=>onMaster(value)}>{value}</RecordLink>}/>
        <Table.Column title="版本" dataIndex="revision"/><Table.Column title="发布状态" dataIndex="status" cell={v=><Status value={v}/>}/>
      </Grid>
    </section>}
    <section className="section"><h2>办理记录</h2>
      <Grid compact items={data.history} primaryKey="event_id">
        <Table.Column title="时间" dataIndex="created_at" cell={date} width={145}/>
        <Table.Column title="操作者" dataIndex="username"/><Table.Column title="动作" dataIndex="action_code" cell={v=>auditLabels[v]||v}/>
        <Table.Column title="说明" dataIndex="detail"/>
      </Grid>
    </section>
    {action && <Dialog visible title={{submit:'提交审核',approve:'审核并发布',reject:'退回申请',cancel:'撤销申请'}[action]}
      closeMode={busy?[]:['close','esc','mask']} onClose={closeDecision} onCancel={closeDecision}
      onOk={execute} okProps={{loading:busy,disabled:noteRequired&&!note.trim()}} cancelProps={{disabled:busy}}>
      <Failure error={error}/>
      {action==='approve' && <p>{linking?'仅关联外部编码，不修改档案属性。':
        row.operation==='UNMERGE'?'两份档案将恢复至原合并前的值，并新增两个发布版本。':
        row.operation==='MERGE'?row.mergeCode+' 将并入 '+row.code+'，来源映射随之转移。':
        row.operation==='RETIRE'?'发布后，此档案将停用。':'发布后，档案变更立即生效。'}</p>}
      <label htmlFor="change-action-note">{action==='reject'?'退回原因（必填）':action==='approve'?'审核意见（必填）':
        action==='cancel'?'撤销原因（选填）':linking?'同一实体核对依据（必填）':'提交说明（有名称匹配候选时必填）'}</label>
      <Input.TextArea id="change-action-note" aria-required={noteRequired} className="full-width" maxLength={500} value={note} onChange={setNote} rows={3}/>
    </Dialog>}
  </Drawer>;
}
