// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import test from 'node:test';
import assert from 'node:assert/strict';
import {parseCsv} from './csv.mjs';
test('解析 BOM、CRLF、字段逗号和双引号',()=>{
  const result=parseCsv('\uFEFFexternal_code,code,name,unit\r\nX1,M1,"精密, ""转轴""",件\r\n',['UNIT']);
  assert.deepEqual(result,[{externalCode:'X1',businessCode:'M1',values:{NAME:'精密, "转轴"',UNIT:'件'}}]);
});
test('拒绝未知字段、重复表头和缺少业务键',()=>{
  for(const value of ['EXTERNAL_CODE,CODE,NAME,SECRET','EXTERNAL_CODE,CODE,NAME,NAME','CODE,NAME']){
    assert.throws(()=>parseCsv(value+'\nA,B,C',[]),/表头/);
  }
});
test('坏行提供物理位置',()=>{
  assert.throws(()=>parseCsv('EXTERNAL_CODE,CODE,NAME\nA,B,C\n\nX,Y',[]),/第 4 行/);
});
test('拒绝超限、空批次和不闭合引号',()=>{
  assert.throws(()=>parseCsv('EXTERNAL_CODE,CODE,NAME\nA,B,"C',[]),/未闭合/);
  assert.throws(()=>parseCsv('EXTERNAL_CODE,CODE,NAME\n',[]),/1 至 100/);
  assert.throws(()=>parseCsv('EXTERNAL_CODE,CODE,NAME\n'+'A,B,C\n'.repeat(101),[]),/1 至 100/);
});
test('保留原始字段空白，并定位跳过空行后的物理行',()=>{
  const rows=parseCsv('EXTERNAL_CODE,CODE,NAME\n Z , X ,  示例  \n\nF,Y, 新值',[],{withLine:true});
  assert.deepEqual(rows.map(x=>[x.line,x.externalCode,x.businessCode,x.values.NAME]),[[2,'Z','X','  示例  '],[4,'F','Y',' 新值']]);
});
test('按 UTF-8 字节而不是字符串长度应用上限',()=>{
  assert.throws(()=>parseCsv('EXTERNAL_CODE,CODE,NAME\nA,B,'+'中'.repeat(180000),[]),/512 KiB/);
});
