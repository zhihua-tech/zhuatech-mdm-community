// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import {randomBytes} from 'node:crypto';
import {spawn} from 'node:child_process';
import {existsSync,mkdirSync,readFileSync,writeFileSync} from 'node:fs';
import {join} from 'node:path';
import {fileURLToPath} from 'node:url';

const project=fileURLToPath(new URL('../',import.meta.url));
const jar=join(project,'backend','target','mdm.jar');
if(!existsSync(jar)) throw Error('请先构建前端并运行 Maven package');
const runtime=join(project,'var');
mkdirSync(runtime,{recursive:true,mode:0o700});
const credentials=join(runtime,'local-admin.json');
let password=process.env.MDM_ADMIN_PASSWORD;
if(!password && !process.env.MDM_DB_URL){
  if(!existsSync(credentials)){
    if(existsSync(join(runtime,'mdm.mv.db'))) throw Error('已有本地数据库；不会重置管理员，请使用现有密码');
    writeFileSync(credentials,JSON.stringify({username:'admin',password:randomBytes(24).toString('base64url')},null,2),{mode:0o600,flag:'wx'});
  }
  password=JSON.parse(readFileSync(credentials,'utf8')).password;
  console.log('本地初始管理员凭据：'+credentials+'（首次初始化有效，不覆盖已改的密码）');
}
const java=process.env.JAVA_HOME?join(process.env.JAVA_HOME,'bin','java'):'java';
const port=process.env.MDM_PORT||18972;
console.log('主数据控制台：http://127.0.0.1:'+port+'/');
const runner=spawn(java,['-jar',jar],{cwd:project,stdio:'inherit',env:{...process.env,...(password?{MDM_ADMIN_PASSWORD:password}:{})}});
runner.on('error',error=>{console.error(error.message);process.exitCode=1;});
for(const signal of ['SIGINT','SIGTERM']) process.on(signal,()=>runner.kill(signal));
runner.on('exit',(code,signal)=>{process.exitCode=code ?? (signal==='SIGINT'?130:143);});
