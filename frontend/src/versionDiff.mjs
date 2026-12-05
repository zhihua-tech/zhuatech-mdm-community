// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
/** 元数据与业务字段分别取值，即使自定义模型使用 STATUS 等编码，也不会覆盖历史状态。 */
export function versionDiff(fields, before, after) {
  const rows = [];
  function append(id, title, left, right, state = false) {
    left = left ?? '';
    right = right ?? '';
    const kind = left === right ? '未变' : left === '' ? '新增' : right === '' ? '移除' : '修改';
    rows.push({id, title, left, right, kind, state});
  }
  append('meta:status', '记录状态', before.status, after.status, true);
  if (before.mergedInto || after.mergedInto) {
    append('meta:target', '合并至', before.mergedInto, after.mergedInto);
  }
  for (const {code, title} of [{code:'NAME', title:'名称'}, ...fields]) {
    append('attr:' + code, title, before.values[code], after.values[code]);
  }
  return rows;
}
