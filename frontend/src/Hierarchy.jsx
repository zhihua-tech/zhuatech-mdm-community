// 上海如静知华信息科技有限公司 · https://www.zhuatech.cn/
import React,{useState} from 'react';
import {Button,Table} from '@alifd/next';
import {Failure,Grid,Heading,Refresh,useQuery} from './client.jsx';

/** 逐级读取生效节点；新增下级复用普通新建申请，不修改父档案。 */
export function Hierarchy({model,parent,onLevel,onExit,onMaster,onCreate}){
  const [cursors,seek]=useState(['']),[tick,bump]=useState(0);
  const result=useQuery('/hierarchies/'+encodeURIComponent(model.code)+'?'+new URLSearchParams({parent,after:cursors.at(-1)}),tick);
  const branch=result.data;
  return <><Heading title={model.title+'层级'} actions={<Button onClick={onExit}>返回目录</Button>}/>
    <Failure error={result.error}/>
    <div className="filters"><nav className="actions" aria-label="层级路径">
      <Button text type="primary" onClick={()=>onLevel('')}>根层级</Button>
      {branch?.path.map((n,i)=><React.Fragment key={n.code}><span aria-hidden="true">/</span>
        {i===branch.path.length-1?<span aria-current="page">{n.name}</span>:
          <Button text type="primary" onClick={()=>onLevel(n.code)}>{n.name}</Button>}</React.Fragment>)}</nav>
      <span className="grow"/><Refresh loading={result.loading} onClick={()=>bump(v=>v+1)}/></div>
    {branch&&<div className="actions">
      {parent&&<Button onClick={()=>onMaster(parent)}>当前档案</Button>}
      {onCreate&&<Button type="primary" onClick={()=>onCreate(branch.field,parent)}>{parent?'申请新增下级':'申请新增根节点'}</Button>}
    </div>}
    <Grid items={branch?.items} loading={result.loading} primaryKey="code" empty={parent?'暂无生效下级':'暂无生效根节点'}>
      <Table.Column title="档案编码" dataIndex="code" cell={v=><Button text type="primary" onClick={()=>onMaster(v)}>{v}</Button>}/>
      <Table.Column title="名称" dataIndex="name"/><Table.Column title="版本" dataIndex="revision" width={78}/>
      <Table.Column title="下级" cell={(_,i,r)=>r.hasChildren?<Button text type="primary" onClick={()=>onLevel(r.code)}>展开下级</Button>:'—'}/>
    </Grid><div className="footer-actions">
      <Button disabled={result.loading||cursors.length===1} onClick={()=>seek(s=>s.slice(0,-1))}>上一页</Button>
      <Button disabled={result.loading||!branch?.nextCursor} onClick={()=>seek(s=>[...s,branch.nextCursor])}>下一页</Button>
    </div></>;
}
