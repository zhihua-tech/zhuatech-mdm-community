// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import test from 'node:test';
import assert from 'node:assert/strict';
import {decimalRange} from './modelRules.mjs';
test('数值区间提示保留零、负数和超过浮点精度的边界；旧模型不显示区间',()=>{
  const f={type:'DECIMAL'};
  assert.equal(decimalRange(f),'');
  assert.equal(decimalRange({...f,minimum:'0'}),'不小于 0');
  assert.equal(decimalRange({...f,maximum:'0'}),'不大于 0');
  assert.equal(decimalRange({...f,minimum:'-0.000001',maximum:'999999999999999999.999999'}),'-0.000001 至 999999999999999999.999999（含边界）');
  assert.equal(decimalRange({type:'TEXT',minimum:'0'}),'');
});
