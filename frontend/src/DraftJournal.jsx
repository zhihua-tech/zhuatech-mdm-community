// 上海如静知华信息科技有限公司 · https://www.zhuatech.cn/
import React,{useState} from 'react';
import {Button,Dialog,Table} from '@alifd/next';
import {date,Failure,Grid,Pager,useQuery} from './client.jsx';
import {DifferenceGrid} from './ModelComparison.jsx';

const states={OPEN:'当前草稿',REPLACED:'已有后续修改',DISCARDED:'已撤销',PUBLISHED:'已发布'};
export function DraftJournal({domain,published,onClose,onVersion}){
  const [page,turn]=useState(1),[number,select]=useState(null),[tick,bump]=useState(0);
  const path='/models/'+encodeURIComponent(domain)+'/draft-history';
  const query=new URLSearchParams({page});if(published)query.set('publishedVersion',published);
  const list=useQuery(path+'?'+query,tick),detail=useQuery(number?path+'/'+number:null,tick),snap=detail.data;
  const label=published?'V'+published+' 的草稿记录':'模型草稿记录';
  return <Dialog visible title={label+' · '+domain} className="editor" style={{width:870}} footer={false} onClose={onClose}>
    <Failure error={list.error||detail.error}/>
    <div className="filters"><Button onClick={()=>bump(v=>v+1)}>刷新</Button></div>
    <Grid compact primaryKey="number" items={list.data?.items} loading={list.loading} empty="暂无草稿留档">
      <Table.Column title="留档号" dataIndex="number" cell={v=><Button text type="primary" onClick={()=>select(v)}>#{v}</Button>}/>
      <Table.Column title="基准" dataIndex="baseVersion" cell={v=>'V'+v}/>
      <Table.Column title="保存人" dataIndex="savedBy" cell={v=>v||'升级前 · 未记录'}/>
      <Table.Column title="保存时间" dataIndex="savedAt" cell={date}/><Table.Column title="修订原因" dataIndex="reason"/>
      <Table.Column title="结果" cell={(_,i,r)=>r.publishedVersion?<Button text type="primary" onClick={()=>onVersion(r.publishedVersion)}>发布为 V{r.publishedVersion}</Button>:states[r.outcome]}/>
    </Grid><Pager data={list.data} onPage={v=>{turn(v);select(null);}}/>
    {number&&<section className="section"><h2>留档 #{number} · 本次保存差异</h2>{snap&&<>
      <p>{states[snap.selected.outcome]}{snap.selected.closedBy?' · '+snap.selected.closedBy+' · '+date(snap.selected.closedAt):''}</p>
      {snap.previous&&<p>上次：{snap.previous.reason}　 本次：{snap.selected.reason}</p>}</>}
      <DifferenceGrid rows={snap?.differences||[]} loading={detail.loading} left={snap?.previous?'上次保存 #'+snap.previous.number:'基准 V'+(snap?.selected.baseVersion||'—')}
        right={'本次 #'+number} empty="定义未变，请核对修订原因"/>
    </section>}
  </Dialog>;
}
