import test from 'node:test';
import assert from 'node:assert/strict';
import {filterError,operators} from './fieldFilters.mjs';
const fields=[{code:'N',type:'DECIMAL'},{code:'T',type:'TEXT'}];
test('字段条件按发布类型限制，零和无值分别处理',()=>{
  assert.ok(!operators('TEXT').includes('GTE'));
  assert.equal(filterError([{field:'N',op:'BETWEEN',value:'0',upper:'2'},{field:'T',op:'EMPTY'}],fields),'');
  assert.ok(filterError([{field:'N',op:'BETWEEN',value:'0'}],fields));
  assert.ok(filterError([{field:'N',op:'EMPTY'},{field:'N',op:'PRESENT'}],fields));
});
