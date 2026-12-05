// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
// 只折叠已知演示模板。业务意见（包括演示中的具体退回原因）默认显示原文。
export function isSampleNote(action, detail) {
  return (action==='CHANGE_SUBMITTED' && detail==='【演示】核对样例编码、属性及来源关系')
    || (action==='CHANGE_PUBLISHED' && detail==='【演示】样例审核通过');
}
