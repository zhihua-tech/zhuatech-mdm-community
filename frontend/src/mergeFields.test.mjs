// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import test from 'node:test';
import assert from 'node:assert/strict';
import {compareFields} from './mergeFields.mjs';
test('合并业务字段比较保留空值、手工覆盖值及高精度原文，不包含系统编码',()=>{
  const fields=[{code:'RATE',title:'比率'},{code:'ALIAS',title:'别名'}];
  const rows=compareFields(fields,{RATE:'0',CODE:'A'}, {RATE:'999999999999999999.999998',ALIAS:'旧简称'}, {RATE:'0.000001'});
  assert.deepEqual(rows.map(r=>[r.id,r.retained,r.incoming,r.proposed]),[
    ['RATE','0','999999999999999999.999998','0.000001'],['ALIAS','','旧简称','']]);
});
