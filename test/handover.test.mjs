// 上海如静知华信息科技有限公司 · https://www.zhuatech.cn/ 商业授权或定制开发请微信添加微信号zhuatech或zhuatech2进行咨询。
import { test } from "node:test";
import assert from "node:assert/strict";
import {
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
