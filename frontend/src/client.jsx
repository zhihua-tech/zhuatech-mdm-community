// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import React, { useEffect, useState } from 'react';
import { Button, Message, Pagination, Select, Table } from '@alifd/next';

export const tokenKey = 'zhuatech-mdm-session';
export async function api(path, { method = 'GET', body, signal } = {}) {
  const token = sessionStorage.getItem(tokenKey);
  const response = await fetch('/api' + path, {
    method, signal: signal || AbortSignal.timeout(25000),
    headers: { Authorization: 'Bearer ' + (token || ''),
      ...(body === undefined ? {} : { 'Content-Type': 'application/json' }) },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const result = await response.text();
  let data;
  try { data = result ? JSON.parse(result) : null; }
  catch { throw Error('服务未返回有效结果，请刷新记录确认操作状态'); }
  if (!response.ok) {
    if (response.status === 401 && path !== '/login' && token === sessionStorage.getItem(tokenKey)) {
      sessionStorage.removeItem(tokenKey);
      window.dispatchEvent(new Event('mdm-session-expired'));
    }
    throw Error([data?.message || data?.detail || ('请求失败 (' + response.status + ')'),
      ...(data?.issues || []).map(issue => issue.field + '：' + issue.message)].join('；'));
  }
  return data;
}

export function useQuery(path, refresh, body) {
  const payload=body===undefined?'':JSON.stringify(body);
  const [state, setState] = useState({ data: null, loading: Boolean(path), error: '', path, refresh,payload });
  useEffect(() => {
    if (!path) return;
    const abort = new AbortController();
    setState({ data: null, loading: true, error: '', path, refresh,payload });
    api(path, { ...(payload?{method:'POST',body:JSON.parse(payload)}:{}),signal: AbortSignal.any([abort.signal, AbortSignal.timeout(25000)]) })
      .then(data => { if (!abort.signal.aborted) setState({ data, loading: false, error: '', path, refresh,payload }); })
      .catch(error => { if (!abort.signal.aborted) setState({ data: null, loading: false, error: error.message, path, refresh,payload }); });
    return () => abort.abort();
  }, [path, refresh,payload]);
  return state.path===path && state.refresh===refresh && state.payload===payload ? state : {data:null,loading:Boolean(path),error:''};
}

export const states = {
  ACTIVE:['生效','ok'], RETIRED:['已停用','neutral'], MERGED:['已合并','neutral'],
  DRAFT:['草稿','neutral'], SUBMITTED:['待审核','wait'], PUBLISHED:['已发布','ok'],
  REJECTED:['已退回','bad'], CANCELLED:['已撤销','neutral'],
};
export const roles = { ADMIN:'系统管理员', STEWARD:'数据专员', REVIEWER:'审核员', READER:'只读用户', INGEST:'接入账号', CONSUMER:'订阅账号' };
export const operations = { CREATE:'新增', UPDATE:'修订', RETIRE:'停用', MERGE:'合并', LINK_SOURCE:'仅关联来源', UNMERGE:'撤销合并' };
export const auditLabels = {VIEW_SAVE:'保存个人视图',VIEW_REMOVE:'删除个人视图',QUALITY_BATCH:'批量创建补录单',QUALITY_START:'发起完整性检查',QUALITY_FINISH:'完成完整性检查',QUALITY_CANCEL:'终止完整性检查',QUALITY_REPAIR:'发起缺值补录',
  FEED_INIT_START:'开始首次复制',FEED_INIT_FAILURE:'首次复制处理失败',FEED_INIT_COMPLETE:'首次复制衔接增量',
  CHOICE_RULE:'维护来源字典映射',FEED_ACK:'订阅方确认处理',FEED_FAILURE:'订阅方报告失败',CHANGE_CREATE:'创建草稿',CHANGE_EDIT:'编辑草稿',CHANGE_SUBMITTED:'提交审核',
  CHANGE_REJECTED:'退回申请',CHANGE_CANCELLED:'撤销申请',CHANGE_PUBLISHED:'审核发布',IMPORT:'批次入库',
  SOURCE_CREATE:'登记来源',MODEL_CREATE:'启用模型',MODEL_DRAFT:'保存模型草稿',MODEL_PUBLISH:'发布模型版本',MODEL_DISCARD:'撤销模型草稿',
  MATCH_EXCLUDE:'确认不同实体',MATCH_RESET:'恢复重复候选',ACCOUNT_CREATE:'创建账号',ACCOUNT_STATUS:'变更账号状态',PASSWORD_CHANGE:'修改密码'};
export const types = { TEXT:'文本', DECIMAL:'数值', DATE:'日期', CHOICE:'字典', REFERENCE:'主数据引用' };
export const date = value => value ? new Date(value).toLocaleString('zh-CN', { hour12:false }) : '—';

export function Status({value, label}) {
  const [name, tone] = states[value] || [value || '—','neutral'];
  return <span className={'record-status '+tone}><i aria-hidden="true"/>{label || name}</span>;
}
export function Failure({error}) {
  return error ? <Message type="error" title={error} className="notice"/> : null;
}
export function Grid({ items, loading, children, primaryKey='id', empty='暂无记录', compact=false }) {
  return <div className="table-scroll"><Table hasBorder={false} size={compact?'small':'medium'}
    primaryKey={primaryKey} loading={loading} dataSource={items || []} emptyContent={empty}>{children}</Table></div>;
}
export function Pager({ data, onPage }) {
  if (!data) return null;
  return <div className="pager"><span>共 {data.total} 条</span><Pagination current={data.page} total={data.total}
    pageSize={data.size} onChange={onPage} hideOnlyOnePage/></div>;
}
export function Pick({ label, value, options, onChange, ...props }) {
  return <Select aria-label={label} value={value} onChange={onChange}
    dataSource={options.map(o => typeof o === 'string' ? {label:o,value:o} : o)} {...props}/>;
}
export function Heading({title, actions, children}) {
  return <header className="page-heading"><div><h1>{title}</h1>{children && <p>{children}</p>}</div><div className="actions">{actions}</div></header>;
}
export function Refresh({onClick, loading}) {
  return <Button onClick={onClick} loading={loading}>刷新</Button>;
}
export function downloadCsv(name, text) {
  const link = document.createElement('a');
  const url = URL.createObjectURL(new Blob(['\uFEFF', text], {type:'text/csv;charset=utf-8'}));
  link.href = url;
  link.download = name;
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}
