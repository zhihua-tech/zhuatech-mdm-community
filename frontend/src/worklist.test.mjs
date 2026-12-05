// 上海如静知华信息科技有限公司 · https://www.zhuatech.cn/
import {test} from 'node:test';
import assert from 'node:assert/strict';
import {defaultWorklist,worklistOptions,worklistStates,needsDecisionNote} from './worklist.mjs';

test('工作清单只展示当前角色能用的视图及状态',()=>{
  assert.deepEqual(worklistOptions('STEWARD').map(o=>o.value),['ALL','PREPARE']);
  assert.deepEqual(worklistOptions('REVIEWER').map(o=>o.value),['ALL','REVIEW']);
  assert.equal(worklistOptions('ADMIN').length,3);
  assert.equal(defaultWorklist('REVIEWER'),'REVIEW');
  assert.deepEqual(worklistStates('ADMIN','PREPARE'),['DRAFT','REJECTED']);
  assert.deepEqual(worklistStates('REVIEWER','ALL'),['SUBMITTED','REJECTED','PUBLISHED']);
});
test('审核、退回、来源关联及已知同名候选需说明，普通提交与撤销不强制',()=>{
  for(const action of ['approve','reject']) assert.equal(needsDecisionNote(action,false,false),true);
  assert.equal(needsDecisionNote('submit',false,false),false);
  assert.equal(needsDecisionNote('submit',true,false),true);
  assert.equal(needsDecisionNote('submit',false,true),true);
  assert.equal(needsDecisionNote('cancel',true,true),false);
});
