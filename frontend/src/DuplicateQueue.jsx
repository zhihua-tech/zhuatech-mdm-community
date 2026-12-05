// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import React,{useState} from 'react';
import {Button,Dialog,Drawer,Input,Message,Table} from '@alifd/next';
import {api,date,Failure,Grid,Heading,Pager,useQuery} from './client.jsx';

function CursorNav({stack,move,next,loading}) {
  return <div className="actions"><Button disabled={loading||stack.length<2} onClick={()=>move(stack.slice(0,-1))}>上一页</Button>
    <Button disabled={loading||!next} onClick={()=>move([...stack,next])}>下一页</Button></div>;
}

/** 候选结果只供人工核对，发起操作复用目录的双档案版本校验及独立审核。 */
export function DuplicateQueue({model,writable,onOpen,onMerge,onClose,standalone=false}) {
  const [group,choose]=useState(null),[keep,retain]=useState(null);
  const [groups,goGroups]=useState(['']),[members,goMembers]=useState(['']);
  const [history,setHistory]=useState(false),[page,setPage]=useState(1),[tick,bump]=useState(0);
  const [action,act]=useState(null),[reason,note]=useState(''),[error,fail]=useState(''),[busy,wait]=useState(false);
  const path='/duplicate-groups'+(group?'/'+group.key:'')+'?'+new URLSearchParams({domain:model.code,after:(group?members:groups).at(-1),...(keep?{anchor:keep.code}:{})});
  const result=useQuery(history?null:path,tick), rows=result.data?.items;
  const log=useQuery(history?'/match-exclusions?'+new URLSearchParams({domain:model.code,page}):null,tick);
  function prompt(item){act(item);note('');fail('');}
  async function save(){
    if(!reason.trim()||busy)return;
    wait(true);fail('');
    try{
      const reset=action.kind==='reset';
      await api('/match-exclusions'+(reset?'/'+action.id+'/reset':'')+'?domain='+encodeURIComponent(model.code),
        {method:'POST',body:reset?{reason}:{a:keep.code,b:action.code,aRevision:keep.revision,bRevision:action.revision,reason}});
      act(null);select(null);goGroups(['']);setPage(1);bump(n=>n+1);Message.success(reset?'已恢复候选':'已记录核对结论');
    }catch(e){fail(e.message);}finally{wait(false);}
  }
  function select(g){choose(g);retain(null);goMembers(['']);}
  const body=<>
    <div className="filters"><Button onClick={()=>{setHistory(!history);select(null);goGroups(['']);setPage(1);}}>{history?'返回候选清单':'查看排除记录'}</Button></div>
    <Failure error={result.error||log.error}/>
    {history?<><Grid compact items={log.data?.items} loading={log.loading} empty="没有排除记录">
      <Table.Column title="核对档案" cell={(_,i,r)=>r.a_code+' V'+r.a_revision+' / '+r.b_code+' V'+r.b_revision}/>
      <Table.Column title="核对依据" dataIndex="reason"/><Table.Column title="经办 / 时间" cell={(_,i,r)=>r.decided_by+' · '+date(r.decided_at)}/>
      <Table.Column title="结论" cell={(_,i,r)=>r.status==='RESET'?'已恢复：'+r.reset_reason:r.status==='STALE'?'版本已变化':'排除中'}/>
      {writable && <Table.Column title="操作" cell={(_,i,r)=>r.status==='ACTIVE'?<Button text onClick={()=>prompt({...r,kind:'reset'})}>恢复候选</Button>:'—'}/>}
    </Grid><Pager data={log.data} onPage={setPage}/></>:!group?<><p>{model.nameRule==='CN_COMPANY'?'按中文企业名称主体分组':'按规范化名称分组'}，仅列出仍待核对的生效档案。</p>
      <Grid compact items={rows} loading={result.loading} primaryKey="key" empty="没有待核对的候选组">
        <Table.Column title="名称" dataIndex="name"/><Table.Column title="档案数" dataIndex="count"/>
        <Table.Column title="操作" cell={(_,i,g)=><Button text type="primary" onClick={()=>select(g)}>核对档案</Button>}/>
      </Grid></>:<>
      <div className="filters"><Button onClick={()=>select(null)}>返回候选组</Button><strong>{group.name}</strong></div>
      {writable && <p>{keep?'核对档案：'+keep.code+'。合并时保留此档案。':'先选定一条档案，再核对另一条。'}
        {keep && <Button text onClick={()=>{retain(null);goMembers(['']);}}>重新选择</Button>}</p>}
      <Grid compact items={rows} loading={result.loading} primaryKey="code" empty="本页无候选档案">
        <Table.Column title="编码" dataIndex="code" cell={code=><Button text type="primary" onClick={()=>onOpen(code)}>{code}</Button>}/>
        <Table.Column title="名称" dataIndex="name"/><Table.Column title="版本" dataIndex="revision"/>
        {writable && <Table.Column title="操作" cell={(_,i,r)=><div className="actions">
          {!keep && <Button text type="primary" onClick={()=>{retain(r);goMembers(['']);}}>选为核对档案</Button>}
          {keep && <><Button text type="primary" onClick={()=>onMerge(keep,r)}>对比并申请合并</Button>
            <Button text onClick={()=>prompt({...r,kind:'exclude'})}>确认不同实体</Button></>}</div>}/>}
      </Grid></>}
    {!history && <CursorNav stack={group?members:groups} move={group?goMembers:goGroups} next={result.data?.nextCursor} loading={result.loading}/>}
    {action && <Dialog visible title={action.kind==='reset'?'恢复候选':'确认不同实体'} onOk={save}
      okProps={{loading:busy,disabled:busy||!reason.trim()}} onCancel={()=>{if(!busy)act(null);}} onClose={()=>{if(!busy)act(null);}}>
      <p>{action.kind==='reset'?action.a_code+' / '+action.b_code:keep.code+' / '+action.code}</p>
      {action.kind==='exclude' && <Grid compact items={[{code:'NAME',title:'名称'},...model.fields]} primaryKey="code">
        <Table.Column title="字段" dataIndex="title"/><Table.Column title={keep.code} cell={(_,i,f)=>keep.values[f.code]||'—'}/>
        <Table.Column title={action.code} cell={(_,i,f)=>action.values[f.code]||'—'}/></Grid>}
      <Failure error={error}/><label>{action.kind==='reset'?'恢复原因':'核对依据'} *<Input.TextArea value={reason} onChange={note} maxLength={500}/></label>
    </Dialog>}
  </>;
  return standalone?<><Heading title="重复候选"/>{body}</>:<Drawer visible title={model.title+' · 重复候选'} width="min(860px, 100vw)" onClose={onClose} shouldLockScroll>{body}</Drawer>;
}
