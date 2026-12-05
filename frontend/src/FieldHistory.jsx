// 上海如静知华信息科技有限公司 · https://www.zhuatech.cn/
import React,{useState} from 'react';
import {Button,Dialog,Table} from '@alifd/next';
import {date,Failure,Grid,operations,Pick,useQuery} from './client.jsx';

const kinds={SET:'首次填入 / 补值',CHANGED:'修改',CLEARED:'清空',BASELINE_UNKNOWN:'前序凭据缺失'};
const channels={IMPORT:'来源批次',QUALITY:'缺值补录',MERGE:'合并',RESTORE:'撤销合并',GOVERNANCE:'治理申请'};
const show=v=>v==null||v===''?'（空）':v;
export function FieldHistory({model,code,at,initialField,onClose,onChange}){
  const [field,pick]=useState(initialField||'NAME'),[pages,go]=useState([null]),[event,open]=useState(null);
  const root='/masters/'+encodeURIComponent(model.code)+'/'+encodeURIComponent(code)+'/field-history';
  const params=new URLSearchParams({field,atRevision:at});if(pages.at(-1)!=null)params.set('before',pages.at(-1));
  const result=useQuery(root+'?'+params,0),t=result.data;
  const detail=useQuery(event?root+'/'+event.revision+'?'+new URLSearchParams({field}):null,0),e=detail.data;
  return <Dialog visible title={'字段沿革 · '+code} className="editor" style={{width:860}} footer={false} onClose={onClose}>
    <div className="filters"><Pick label="追溯字段" options={[{value:'NAME',label:'名称'},...model.fields.map(f=>({value:f.code,label:f.title+' · '+f.code}))]}
      value={field} onChange={v=>{pick(v);go([null]);open(null);}}/>
      {t&&<span>档案 V{at}：{t.definedAtAnchor?show(t.value):'当时模型尚无此字段'}</span>}</div>
    <Failure error={result.error||detail.error}/>
    <Grid compact primaryKey="revision" loading={result.loading} items={t?.items} empty={t?.nextBefore?'本段未发生字段变化，可继续检查更早版本':'本段没有字段变化'}>
      <Table.Column title="档案版本" dataIndex="revision"/><Table.Column title="发布时间" dataIndex="publishedAt" cell={date}/>
      <Table.Column title="业务操作" dataIndex="operation" cell={v=>operations[v]||v}/><Table.Column title="变化" dataIndex="kind" cell={v=>kinds[v]}/>
      <Table.Column title="变更前" cell={(_,i,r)=>r.kind==='BASELINE_UNKNOWN'?'未知':show(r.before)}/><Table.Column title="生效值" dataIndex="after" cell={show}/>
      <Table.Column title="依据" cell={(_,i,r)=>r.changeId?<Button text type="primary" onClick={()=>open(r)}>查看依据</Button>:'—'}/>
    </Grid><div className="footer-actions">
      {t&&<span>本段已检查 {t.checkedVersions} 个档案版本</span>}
      <Button disabled={pages.length===1||result.loading} onClick={()=>{go(p=>p.slice(0,-1));open(null);}}>较新版本</Button>
      <Button disabled={!t?.nextBefore||result.loading} onClick={()=>{go(p=>[...p,t.nextBefore]);open(null);}}>更早版本</Button>
    </div>
    {e&&event&&<section className="section"><h2>V{event.revision} 的发布依据</h2>
      <dl className="detail-list"><dt>办理途径</dt><dd>{channels[e.channel]}</dd><dt>发起 / 审核</dt><dd>{e.initiator} / {e.approver}</dd>
        {e.batchSource&&<><dt>上报批次</dt><dd>{e.batchSource} / {e.batchKey} · {e.externalCode}</dd>
          <dt>该字段原报值</dt><dd>{e.supplied?show(e.raw):'本行未上报'}</dd></>}
        {e.ruleVersion!=null&&<><dt>字典转换</dt><dd>{e.translated} · 规则 V{e.ruleVersion}</dd></>}
        {e.winningSource&&<><dt>按规则采信</dt><dd>{e.winningSource}{e.winningObservation?' / '+e.winningObservation.batchKey+' · '+e.winningObservation.externalCode+' · '+show(e.winningObservation.value):''}</dd></>}
        {e.qualityRun&&<><dt>补录来源</dt><dd><a href={'#quality?'+new URLSearchParams({domain:model.code,run:e.qualityRun})}>查看完整性检查</a></dd></>}
        {e.originalMerge&&<><dt>撤销的合并单</dt><dd>{e.originalMerge}</dd></>}
        <dt>发布模型</dt><dd><a href={'#models?'+new URLSearchParams({domain:model.code,version:event.modelVersion})}>V{event.modelVersion}</a></dd>
      </dl>{onChange&&<Button text type="primary" onClick={()=>onChange(event.changeId)}>查看审批单</Button>}</section>}
  </Dialog>;
}
