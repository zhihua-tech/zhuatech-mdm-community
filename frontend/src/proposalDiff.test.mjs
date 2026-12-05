// 上海如静知华信息科技有限公司 · https://www.zhuatech.cn/
import assert from 'node:assert/strict';
import {test} from 'node:test';
import {proposalDiff} from './proposalDiff.mjs';

test('申请差异保留零值、清空值和文本占位字符，忽略未改字段',()=>{
  const data={base:{B:'以前',C:'—',D:'不变'},change:{values:{A:'0',C:'—',D:'不变'}},
    current:{},mergeBase:{}};
  const rows=proposalDiff({A:'数值',B:'原字段',C:'备注',D:'名称'},data,false,false);
  assert.deepEqual(rows.map(x=>x.changes),['新增','清空','','']);
  assert.equal(rows[0].next,'0');
  assert.equal(rows[2].base,'—');
});

test('选用保留方时也展示两方差异，过期字段可见但不标为申请人修改',()=>{
  const data={base:{A:'甲',B:'1'},change:{mergeCode:'D2',values:{A:'甲',B:'1'}},
    current:{values:{A:'甲',B:'2'}},mergeBase:{A:'乙',B:'1'},mergeCurrent:{values:{A:'丙',B:'1'}}};
  assert.deepEqual(proposalDiff({A:'名称',B:'尺寸'},data,true,true).map(x=>x.changes),
    ['两方不同、来源已变','基准已变']);
  assert.deepEqual(proposalDiff({A:'名称',B:'尺寸'},data,false,false).map(x=>x.changes),['两方不同','']);
});
