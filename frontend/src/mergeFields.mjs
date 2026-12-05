// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
/** 仅比较模型声明的业务字段；记录编码、状态和版本不参与人工取值。 */
export function compareFields(fields, retained, incoming, proposed) {
  return fields.map(({code,title,required})=>({id:code,title,required,
    retained:retained[code]??'',incoming:incoming[code]??'',proposed:proposed[code]??''}));
}
