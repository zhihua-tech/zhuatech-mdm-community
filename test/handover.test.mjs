// 上海如静知华信息科技有限公司 · https://www.zhuatech.cn/ 商业授权或定制开发请微信添加微信号zhuatech或zhuatech2进行咨询。
import { test } from "node:test";
import assert from "node:assert/strict";
import {
  compareBatches,
  selectRows,
  evidence,
  reconcile,
  example,
  fields,
  normal,
  csv,
} from "../frontend/public/handover.mjs";
test("抽查正例与风险，输入保持不变", () => {
  const prior = structuredClone(example);
  const out = reconcile(example);
  assert.deepEqual(example, prior);
  assert.ok(out.rows.some((row) => row[1] === normal));
  assert.ok(out.rows.some((row) => row[1] === "同名异码"));
  assert.ok(JSON.stringify(out).includes("ERP.1"));
});
test("拒绝重复、空批次、缺列、未知字段及越界数量", () => {
  for (const a of [
    [],
    [example[0], example[0]],
    [{}],
    [{ ...example[0], extra: 9 }],
    Array(501).fill(example[0]),
  ])
    assert.throws(() => reconcile(a));
});
test("导出不会将外部文本当作表格公式", () => {
  assert.ok(csv([["=2+3", "  @x", 'x"y']]).includes(`"'=2+3","'  @x","x""y"`));
});
test("领域边界及例外处理", () => {
  assert.equal(
    reconcile([
      example[0],
      { ...example[1], 业务编码: "ｍ-１００", 标准名称: "螺母" },
    ]).rows[0][1],
    "同码异名",
  );
  assert.equal(
    reconcile([example[0], { ...example[1], 数据域: "工具" }]).risk,
    0,
  );
});

test("业务纠正后按原始字段重新计算，并区分已恢复与持续异常", () => {
  const fixed = structuredClone(example);
  Object.assign(fixed[1], { 标准名称: "齿轮" });
  const old = structuredClone(example);
  const result = compareBatches(example, fixed);
  assert.deepEqual(example, old);
  assert.equal(result.rows[1][4], "已恢复");
  assert.equal(result.risk, 0);
  assert.equal(result.rows[1][5], reconcile(old).rows[1][1]);
  assert.notEqual(result.rows[1][6], "—");
  assert.equal(compareBatches(fixed, old).rows[1][4], "转为异常");
  assert.equal(compareBatches(old, old).rows[1][4], "持续异常");
  assert.equal(selectRows(result.rows, "risk", "", "").length, 0);
});
test("未提交的异常不能按已解决处理", () => {
  const diff = compareBatches(example, [example[0]]);
  assert.equal(diff.missing, example.length - 1);
  assert.equal(diff.counts.has("已恢复") && diff.counts.get("已恢复") > example.length - 2, false);
  assert.equal(diff.rows.find(r => r[0] === example[1][fields[0]])[4], "本期缺失");
  assert.equal(selectRows(diff.rows, "risk", "", "").length, diff.risk);
  assert.equal(selectRows(diff.rows, "all", "", "本期缺失").length, diff.missing);
});
test("顺序和编号大小写变化不产生虚假缺失", () => {
  const data = structuredClone(example).reverse();
  for (const item of data) item[fields[0]] = item[fields[0]].toLowerCase();
  const diff = compareBatches(example, data);
  assert.equal(diff.missing, 0);
  assert.equal(diff.rows.length, example.length);
  assert.equal(selectRows(diff.rows,"all",example[1][fields[0]],"").length, 1);
  assert.equal(selectRows(diff.rows,"all","__NONE__","").length, 0);
});
test("新增、缺失和仍异常可按变化类型和编号同时筛选", () => {
  const diff = compareBatches([example[0]],example);
  assert.equal(diff.rows[1][4],"新增异常");
  assert.equal(selectRows(diff.rows,"risk",example[1][fields[0]],"新增异常").length, 1);
  assert.equal(selectRows(diff.rows,"risk","","已恢复").length, 0);
  assert.equal(diff.rows[1].length, 7);
  assert.equal([...diff.counts.values()].reduce((a,b) => a+b,0),diff.rows.length);
});
test("基线和新批次分别验证，不接收重复编号或空批次", () => {
  for (const invalid of [[],[example[0],example[0]],null]) {
    assert.throws(()=>compareBatches(invalid,example));
    assert.throws(()=>compareBatches(example,invalid));
  }
});

test("核查清单按选中编号导出，行列一致且输入只读", () => {
  const prior = structuredClone(example);
  const sampleId = example[1][fields[0]];
  const details = evidence(example, [sampleId.toLowerCase()]);
  assert.equal(details.items.length,1);
  assert.equal(details.items[0].length, details.titles.length);
  assert.ok(details.items[0].includes(sampleId));
  assert.deepEqual(example,prior);
  assert.deepEqual(evidence(example,[]).items,[]);
  assert.deepEqual(evidence(example,["NO-MATCH-991"]).items,[]);
  assert.throws(()=>evidence([{}],[]));
});

test("跨来源同域关联不截断，域外不纳入",()=>{
  const batch=Array.from({length:42},(_,i)=>({...example[0],[fields[0]]:"FROM-SOURCE-"+i}));
  const report=evidence([...batch,{...batch[0],[fields[0]]:"OUT",[fields[1]]:"OTHER"}],["FROM-SOURCE-0"]);
  assert.equal(report.items.length,41);
  assert.ok(report.items.at(-1).includes("FROM-SOURCE-41"));
  assert.equal(evidence(batch,batch.map(r=>r[fields[0]])).items.length,861);
  assert.equal(report.items[0][1],"重复来源记录");
});

test("密集冲突禁止静默截断，缩小范围可追溯全部关联", () => {
  const many = Array.from({length: 145}, (_,i) => ({...example[0],[fields[0]]:"ROW-"+i}));
  const ids=many.map(row=>row[fields[0]]);
  assert.throws(()=>evidence(many,ids),/10,000/);
  assert.equal(evidence(many,[ids[0]]).items.length,144);
});
