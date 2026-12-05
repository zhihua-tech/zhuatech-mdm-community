// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import React, {useState} from 'react';
import {Button, Checkbox, Dialog, NumberPicker, Table} from '@alifd/next';
import {date, Failure, Grid, operations, Status, useQuery} from './client.jsx';
import {versionDiff} from './versionDiff.mjs';

/** 仅比较已发布的快照；切换版本时不展示上一组结果。 */
export function VersionCompare({path, code, fields, latest, initialPair, onClose}) {
  const [from, setFrom] = useState(initialPair?.from??latest - 1), [to, setTo] = useState(initialPair?.to??latest);
  const [onlyChanges, setOnlyChanges] = useState(true), [retry, reload] = useState(0);
  const valid = Number.isInteger(from) && Number.isInteger(to) && from > 0 && from < to && to <= latest;
  const query = useQuery(valid ? path + '/versions/compare?' + new URLSearchParams({from,to}) : null, retry);
  const pair = query.data;
  const rows = pair ? versionDiff(pair.afterModel.fields.map(f=>{
    const old=pair.beforeModel.fields.find(x=>x.code===f.code);
    return old && old.title!==f.title ? {...f,title:old.title+' → '+f.title}:f;
  }), pair.before, pair.after) : [];
  const cell = (value, i, item) => item.state ? <Status value={value}/> : <span className="cell-wrap">{value === '' ? '—' : value}</span>;
  return <Dialog visible title={'版本对比 · ' + code} footer={false} className="editor" style={{width:750}} onClose={onClose}>
    <div className="filters">
      <label><span id="version-base-label">基准版本</span> <NumberPicker aria-labelledby="version-base-label"
        min={1} max={latest-1} precision={0} value={from} onChange={setFrom}/></label>
      <label><span id="version-target-label">对比版本</span> <NumberPicker aria-labelledby="version-target-label"
        min={2} max={latest} precision={0} value={to} onChange={setTo}/></label>
      <Checkbox checked={onlyChanges} onChange={setOnlyChanges}>仅看差异</Checkbox>
    </div>
    {!valid && <Failure error="请选择两个已发布版本，基准版本须早于对比版本。"/>}
    <Failure error={query.error}/>
    {query.error && <Button onClick={()=>reload(retry+1)}>重试</Button>}
    {pair && <p className="hint">版本 {from}：{operations[pair.before.operation]} · {date(pair.before.createdAt)}；
      版本 {to}：{operations[pair.after.operation]} · {date(pair.after.createdAt)}</p>}
    {pair&&pair.beforeModel.version!==pair.afterModel.version&&<p><a href={'#models?'+new URLSearchParams({domain:pair.beforeModel.code,
      from:pair.beforeModel.version,to:pair.afterModel.version})}>查看两次发布采用的模型差异（V{pair.beforeModel.version} → V{pair.afterModel.version}）</a></p>}
    {valid && !query.error && <Grid compact items={onlyChanges ? rows.filter(row=>row.kind !== '未变') : rows}
      loading={query.loading} empty="两个版本的档案字段和状态一致">
      <Table.Column title="字段" dataIndex="title"/><Table.Column title={'版本 '+from} dataIndex="left" cell={cell}/>
      <Table.Column title={'版本 '+to} dataIndex="right" cell={cell}/><Table.Column title="变化" dataIndex="kind" width={66}/>
    </Grid>}
  </Dialog>;
}
