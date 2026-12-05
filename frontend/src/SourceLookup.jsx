// 上海如静知华信息科技有限公司 · https://www.zhuatech.cn/
import React, {useState} from 'react';
import {Button, Dialog, Input, Table} from '@alifd/next';
import {Failure, Grid, Heading, Status, useQuery} from './client.jsx';

/** 查到的是当下的黄金档案，不是某次导入时暂存的申请。 */
export function SourceLookup({model,onClose,onOpen,standalone=false}) {
  const [source,setSource]=useState(''), [external,setExternal]=useState('');
  const [path,search]=useState(null), [refresh,bump]=useState(0);
  const result=useQuery(path,refresh);
  const submit=e=>{
    e.preventDefault();
    if (!source.trim() || !external.trim()) return;
    search('/source-lookup?'+new URLSearchParams({domain:model.code,source:source.trim(),externalCode:external.trim()}));
    bump(n=>n+1);
  };
  const body=<>
    <form className={standalone?'form-grid lookup-form':'form-grid'} onSubmit={submit}>
      <label><span>来源系统编码 *</span><Input aria-label="来源系统编码" maxLength={40} value={source}
        onChange={v=>{setSource(v);search(null);}}/></label>
      <label><span>外部编码 *</span><Input aria-label="外部编码" maxLength={64} value={external}
        onChange={v=>{setExternal(v);search(null);}}/></label>
      <div className="footer-actions"><Button type="primary" htmlType="submit" loading={result.loading}
        disabled={!source.trim()||!external.trim()}>查询映射</Button></div>
    </form>
    <Failure error={result.error}/>
    {result.data && <section className="section"><Grid compact items={result.data} primaryKey="code" empty="未找到已发布的来源映射">
      <Table.Column title="黄金编码" dataIndex="code" cell={v=><Button text type="primary" className="record-link" onClick={()=>onOpen(v)}>{v}</Button>}/>
      <Table.Column title="名称" dataIndex="name"/><Table.Column title="状态" dataIndex="status" cell={v=><Status value={v}/>}/>
      <Table.Column title="版本" dataIndex="revision" width={60}/>
    </Grid></section>}
  </>;
  return standalone?<><Heading title="来源编码反查"/>{body}</>:<Dialog visible title={'按来源编码查找 · '+model.title} className="editor" style={{width:640}} footer={false} onClose={onClose}>{body}</Dialog>;
}
