// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
// 按 CSV 引号转义规则解析；保留原始行号，禁止静默跳过坏行。
export function parseCsv(text, allowed, {withLine = false} = {}) {
  const source = text.replace(/^\uFEFF/, '').replace(/\r\n?/g, '\n');
  if (new TextEncoder().encode(source).length > 512 * 1024) throw Error('文件不能超过 512 KiB');
  const records = [];
  let row = [], cell = '', quoted = false, ended = false, line = 1, start = 1;
  const pushCell = () => { row.push(cell); cell = ''; ended = false; };
  const pushRow = () => {
    pushCell();
    if (row.some(value=>value.trim()!=='') || row.length > 1) records.push({ row, start });
    row = [];
  };
  for (let i = 0; i < source.length; i++) {
    const ch = source[i];
    if (quoted) {
      if (ch === '"' && source[i + 1] === '"') { cell += '"'; i++; }
      else if (ch === '"') { quoted = false; ended = true; }
      else { cell += ch; if (ch === '\n') line++; }
    } else if (ch === ',') pushCell();
    else if (ch === '\n') { pushRow(); line++; start = line; }
    else if (ended) throw Error('第 ' + line + ' 行引号后存在非法字符');
    else if (ch === '"' && cell === '') quoted = true;
    else if (ch === '"') throw Error('第 ' + line + ' 行存在非法引号');
    else cell += ch;
  }
  if (quoted) throw Error('第 ' + start + ' 行的引号未闭合');
  pushRow();
  const header = records.shift()?.row.map(x => x.trim().toUpperCase()) || [];
  const known = new Set(['EXTERNAL_CODE', 'CODE', 'NAME', ...allowed]);
  if (!['EXTERNAL_CODE', 'CODE', 'NAME'].every(x => header.includes(x)) || header.some(x => !known.has(x))
      || new Set(header).size !== header.length) throw Error('表头重复、缺少 EXTERNAL_CODE / CODE / NAME，或不属于当前模型');
  if (records.length < 1 || records.length > 100) throw Error('每批需要 1 至 100 条记录');
  return records.map(({ row, start }) => {
    if (row.length !== header.length) throw Error('第 ' + start + ' 行列数不匹配');
    const { EXTERNAL_CODE, CODE, ...values } = Object.fromEntries(header.map((name, i) => [name, row[i]]));
    return { externalCode: EXTERNAL_CODE.trim(), businessCode: CODE.trim(), values, ...(withLine ? {line:start} : {}) };
  });
}
