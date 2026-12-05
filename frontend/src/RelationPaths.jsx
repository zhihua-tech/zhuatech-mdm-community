// 上海如静知华信息科技有限公司 · https://www.zhuatech.cn/
import React,{useState} from 'react';
import {Button,Dialog,Message,Table} from '@alifd/next';
import {Failure,Grid,Pager,Pick,useQuery} from './client.jsx';

/** 三层内按实际引用字段解释直接与间接关系，不以名义数据域关系替代已发布记录。 */
export function RelationPaths({domain,code,models,onClose,onOpen}){
  const [direction,dir]=useState('INBOUND'),[depth,levels]=useState('2'),[page,turn]=useState(1);
  const [selected,pick]=useState(null);
  const result=useQuery('/masters/'+encodeURIComponent(domain)+'/'+encodeURIComponent(code)+'/relation-paths?'+
    new URLSearchParams({direction,depth}),0),r=result.data;
  const catalog=Object.fromEntries(models.map(m=>[m.code,m]));
  function change(set,v){set(v);turn(1);pick(null);}
  const title=d=>catalog[d]?.title||d;
  const size=12,items=r?.items||[],direct=items.filter(x=>x.distance===1).length;
  return <Dialog visible title={'引用路径 · '+code} className="editor" style={{width:860}} footer={false} onClose={onClose}>
    <div className="filters"><Pick label="引用方向" value={direction} onChange={v=>change(dir,v)}
      options={[{value:'INBOUND',label:'哪些档案依赖它'},{value:'OUTBOUND',label:'它依赖哪些档案'}]}/>
      <Pick label="查找层数" value={depth} onChange={v=>change(levels,v)} options={['1','2','3'].map(v=>({value:v,label:v+' 层'}))}/>
      {r&&<span>已找到：直接 {direct} 条，间接 {items.length-direct} 条</span>}</div>
    <Failure error={result.error}/>
    {r?.truncated&&<Message type="warning" title="本次查询已达到展示上限。可从中间档案继续查看，不能据此认定没有其他引用。"/>}
    <Grid compact items={items.slice((page-1)*size,page*size)} primaryKey={x=>x.record.domain+'/'+x.record.code}
      loading={result.loading} empty="指定层数内没有可见的生效引用">
      <Table.Column title="依赖层级" width={90} cell={(_,i,x)=>x.distance===1?'直接':'间接 · '+x.distance+' 层'}/>
      <Table.Column title="数据域" cell={(_,i,x)=>title(x.record.domain)}/><Table.Column title="编码" cell={(_,i,x)=>x.record.code}/>
      <Table.Column title="档案名称" cell={(_,i,x)=>x.record.name}/>
      <Table.Column title="操作" cell={(_,i,x)=><div className="actions"><Button text type="primary" onClick={()=>pick(x)}>查看路径</Button>
        {onOpen&&<Button text type="primary" onClick={()=>onOpen(x.record)}>档案</Button>}</div>}/>
    </Grid>{items.length>size&&<Pager data={{total:items.length,page,size}} onPage={n=>{turn(n);pick(null);}}/>}
    {selected&&<section className="section"><h2>{selected.record.code} · 引用依据</h2>
      <ol>{selected.path.map((s,i)=><li key={i}>{title(s.sourceDomain)} {s.sourceCode}
        {' 的“'+(catalog[s.sourceDomain]?.fields.find(f=>f.code===s.field)?.title||s.field)+'”引用 '}
        {title(s.targetDomain)} {s.targetCode}</li>)}</ol></section>}
    <p className="hint">仅查当前生效关系，每条档案显示一条最短可见路径。</p>
  </Dialog>;
}
