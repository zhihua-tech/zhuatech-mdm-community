// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import test from 'node:test';
import assert from 'node:assert/strict';
import {isSampleNote} from './auditCopy.mjs';
test('仅匹配指定动作的整条演示模板，不隐藏具体意见',()=>{
  assert.ok(isSampleNote('CHANGE_SUBMITTED','【演示】核对样例编码、属性及来源关系'));
  assert.ok(isSampleNote('CHANGE_PUBLISHED','【演示】样例审核通过'));
  for(const [a,n] of [['CHANGE_REJECTED','【演示】请补充弯曲半径'],['CHANGE_SUBMITTED','已核对编码'],
    ['CHANGE_REJECTED','【演示】样例审核通过'],['CHANGE_PUBLISHED','【演示】样例审核通过；下次检查规格']]){
    assert.equal(isSampleNote(a,n),false);
  }
});
