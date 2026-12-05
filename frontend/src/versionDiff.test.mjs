// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import test from 'node:test';
import assert from 'node:assert/strict';
import {versionDiff} from './versionDiff.mjs';

test('历史字段：新增、移除、保留零值、状态及直接合并去向分别比较', ()=>{
  const fields=['STATUS','RATE','OLD','NEW'].map(code=>({code,title:code}));
  const before={status:'ACTIVE',values:{NAME:'客户',STATUS:'A',RATE:'0',OLD:'甲'}};
  const after={status:'MERGED',mergedInto:'C-2',values:{NAME:'客户',STATUS:'B',RATE:'0',NEW:'乙'}};
  const rows=versionDiff(fields,before,after);
  assert.deepEqual(rows.map(({kind})=>kind),['修改','新增','未变','修改','未变','移除','新增']);
  assert.equal(rows[1].right,'C-2');
  assert.equal(rows[4].left,'0');
});

test('仅来源关联发生变化不误报属性修改', ()=>{
  const snapshot={status:'ACTIVE',values:{NAME:'同一档案'}};
  assert.ok(versionDiff([],snapshot,{...snapshot,operation:'LINK_SOURCE'}).every(row=>row.kind==='未变'));
});
