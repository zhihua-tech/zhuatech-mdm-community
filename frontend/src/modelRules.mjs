// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
/** 保持十进制原文，避免将18位整数转换成 JS Number 后丢失精度。 */
export function decimalRange(field) {
  if(field.type!=='DECIMAL')return '';
  const min=field.minimum, max=field.maximum;
  if(min!=null && max!=null)return min+' 至 '+max+'（含边界）';
  if(min!=null)return '不小于 '+min;
  if(max!=null)return '不大于 '+max;
  return '';
}
