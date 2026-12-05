// 上海如静知华信息科技有限公司 · https://www.zhuatech.cn/
import React,{useState} from 'react';
import {Button,Dialog,Table} from '@alifd/next';
import {Failure,Grid,Pager,Status,useQuery,operations} from './client.jsx';

/** 使用当前模型的正常变更和审批入口，不在预检窗口直接改档案。 */
export function ModelImpact({model,token,kind,close}){
  const [cursors,seek]=useState(['']),[page,setPage]=useState(1);
  const records=kind==='records';
  const query=new URLSearchParams(records?{token,after:cursors.at(-1)}:{token,page});
  const result=useQuery('/models/'+model.code+'/impact/'+kind+'?'+query,0);
  const open=(type,params)=>{location.hash=type+'?'+new URLSearchParams({domain:model.code,...params});};
  return <Dialog visible title={records?'不兼容的生效档案':'阻止发布的未办结申请'} className="editor"
    style={{width:820}} onClose={close} footer={false}>
    <Failure error={result.error}/>
    {records?<><Grid compact items={result.data?.items} loading={result.loading} primaryKey="code"
      empty={result.data?.nextCursor?'本段未发现不兼容档案，可继续扫描':'本段无不兼容档案'}>
      <Table.Column title="档案编码" dataIndex="code"/><Table.Column title="名称" dataIndex="name"/>
      <Table.Column title="版本" dataIndex="revision" width={65}/>
      <Table.Column title="需修正字段" cell={(_,i,row)=><div className="cell-wrap">{row.issues.map(v=><div key={v.field}>{v.message}</div>)}</div>}/>
      <Table.Column title="操作" width={90} cell={(_,i,row)=><Button text type="primary" onClick={()=>open('masters',{record:row.code})}>办理档案</Button>}/>
    </Grid><div className="footer-actions">
      <Button disabled={result.loading||cursors.length<2} onClick={()=>seek(c=>c.slice(0,-1))}>上一段</Button>
      <Button disabled={result.loading||!result.data?.nextCursor} onClick={()=>seek(c=>[...c,result.data.nextCursor])}>下一段</Button>
    </div></>:<><Grid items={result.data?.items} loading={result.loading}>
      <Table.Column title="档案编码" dataIndex="business_code"/>
      <Table.Column title="类型" dataIndex="operation" cell={v=>operations[v]||v}/>
      <Table.Column title="状态" dataIndex="lifecycle" cell={v=><Status value={v}/>}/>
      <Table.Column title="经办人" dataIndex="owner_name"/>
      <Table.Column title="操作" cell={(_,i,row)=><Button text type="primary" onClick={()=>open('changes',{change:row.id})}>查看申请</Button>}/>
    </Grid><Pager data={result.data} onPage={setPage}/></>}
  </Dialog>;
}
