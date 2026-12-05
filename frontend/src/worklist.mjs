// 上海如静知华信息科技有限公司 · https://www.zhuatech.cn/
const allStates = ['DRAFT','SUBMITTED','REJECTED','PUBLISHED','CANCELLED'];
export const defaultWorklist = role => role === 'REVIEWER' ? 'REVIEW' : 'ALL';
export function worklistOptions(role) {
  return [{value:'ALL',label:'全部可见申请'},
    ...(['ADMIN','STEWARD'].includes(role) ? [{value:'PREPARE',label:'待我提交'}] : []),
    ...(['ADMIN','REVIEWER'].includes(role) ? [{value:'REVIEW',label:'待我审核'}] : [])];
}
export function worklistStates(role, list) {
  if (list === 'PREPARE') return ['DRAFT','REJECTED'];
  if (list === 'REVIEW') return ['SUBMITTED'];
  return role === 'REVIEWER' ? ['SUBMITTED','REJECTED','PUBLISHED'] : allStates;
}
/** 必填场景在弹窗先检查，提交时仍由后端用最新数据复核同名候选。 */
export function needsDecisionNote(action,linking,hasCandidates) {
  return action==='approve' || action==='reject' || (action==='submit' && (linking || hasCandidates));
}
