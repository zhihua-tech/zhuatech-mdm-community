// 上海如静知华信息科技有限公司 · https://www.zhuatech.cn/
import React,{useState} from 'react';
import {Button,Dialog,Input,Table} from '@alifd/next';
import {api,date,Failure,Grid,states,useQuery} from './client.jsx';
import {filterOps} from './fieldFilters.mjs';

/** 条件和命中记录分开：恢复视图只应用条件，目录按当前权限重新查询。 */
export function CatalogViews({model,criteria,onApply,onClose}){
  const url='/catalog-views/'+encodeURIComponent(model.code);
  const [tick,bump]=useState(0),[name,rename]=useState(''),[error,fail]=useState(''),[busy,wait]=useState(false),[removing,confirm]=useState(null);
  const list=useQuery(url,tick);
  const summary=c=>[states[c.status]?.[0]||'全部状态',...(c.q?[c.q]:[]),...c.filters.map(f=>
    (model.fields.find(it=>it.code===f.field)?.title||f.field)+' '+filterOps[f.op]+(f.value?' '+f.value:'')+(f.upper?' 至 '+f.upper:''))].join('；');
  async function mutate(fn){if(busy)return;wait(true);fail('');try{await fn();confirm(null);rename('');bump(n=>n+1);}catch(e){fail(e.message);}finally{wait(false);}}
  return <Dialog visible className="editor" style={{width:850}} title="我的视图" footer={false} onClose={()=>{if(!busy)onClose();}}>
    <Failure error={error||list.error}/>
    <p>当前条件：{summary(criteria)}</p>
    <form className="filters" onSubmit={e=>{e.preventDefault();if(name.trim())mutate(()=>api(url,{method:'POST',body:{title:name,modelVersion:model.version,criteria}}));}}>
      <Input aria-label="视图名称" placeholder="视图名称" value={name} onChange={rename} maxLength={60}/>
      <Button type="primary" htmlType="submit" disabled={busy||!name.trim()||list.loading} loading={busy&&!removing}>保存当前条件</Button>
    </form>
    <Grid items={list.data} loading={list.loading} empty="暂无个人视图">
      <Table.Column title="名称" dataIndex="title" width={150}/>
      <Table.Column title="查询条件" cell={(_,i,v)=><><span>{summary(v.criteria)}</span>{!v.usable&&<p>{v.issue}</p>}</>}/>
      <Table.Column title="保存时间" width={155} dataIndex="createdAt" cell={date}/>
      <Table.Column title="操作" width={110} cell={(_,i,v)=><div className="actions">
        <Button text type="primary" disabled={!v.usable||busy} onClick={()=>onApply(v.criteria)}>应用</Button>
        <Button text type="primary" disabled={busy} onClick={()=>confirm(v)}>删除</Button></div>}/>
    </Grid>
    {removing&&<Dialog visible title="删除个人视图" onClose={()=>{if(!busy)confirm(null);}} onCancel={()=>{if(!busy)confirm(null);}}
      onOk={()=>mutate(()=>api(url+'/'+removing.id,{method:'DELETE'}))} okProps={{loading:busy}}>
      删除「{removing.title}」？不会删除主数据档案。</Dialog>}
  </Dialog>;
}
