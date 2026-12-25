// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import React,{useEffect,useState} from 'react';
import {createRoot} from 'react-dom/client';
import {Breadcrumb,Button,ConfigProvider,Icon,Input,Loading,Nav} from '@alifd/next';
import zhCN from '@alifd/next/es/locale/zh-cn';
import './vendor/aliyun-wind.css';
import './style.css';
import {api,Failure,Pick,roles,tokenKey,useQuery} from './client.jsx';
import {Changes,Masters} from './Governance.jsx';
import {Accounts,Addons,Audit,Imports,Models,Password,PublicationFeed} from './Administration.jsx';
import {Quality} from './Quality.jsx';
import {navigation,resolvePage,lists} from './navigation.mjs';

const currentRoute=()=>location.hash.slice(1);

function Login({onLogin, initialError}) {
  const [username,setUser]=useState(''),[password,setPassword]=useState(''),[busy,wait]=useState(false),[error,fail]=useState(initialError);
  async function submit(event) {
    event.preventDefault();
    if(busy)return;
    wait(true);fail('');
    try {
      const session=await api('/login',{method:'POST',body:{username,password}});
      if(['INGEST','CONSUMER'].includes(session.actor.role)) throw Error('集成账号不能登录业务控制台');
      sessionStorage.setItem(tokenKey,session.token);onLogin();
    }catch(e){fail(e.message);}
    finally{wait(false);}
  }
  return <div className="login"><header className="login-head"><Brand/></header>
    <form className="login-panel" onSubmit={submit}>
      <h1>登录主数据控制台</h1><Failure error={error}/>
      <label>账号<Input aria-label="账号" autoComplete="username" value={username} onChange={setUser}/></label>
      <label>密码<Input.Password aria-label="密码" autoComplete="current-password" value={password} onChange={setPassword}/></label>
      <Button type="primary" htmlType="submit" loading={busy}>登录</Button>
      <p className="company">上海如静知华信息科技有限公司</p>
    </form>
  </div>;
}
function Brand(){return <div className="brand"><strong>知华科技</strong><span>主数据控制台</span></div>;}

function Console({session,logout}) {
  const {actor,addons}=session;
  const [route,setRoute]=useState(currentRoute), [domain,setDomain]=useState(''),[tick,bump]=useState(0);
  const [expanded,toggle]=useState(false),[password,setPassword]=useState(false);
  const models=useQuery('/models',tick);
  const visible=navigation(actor.role,addons);
  const [page,params='']=route.split('?',2);
  const link=new URLSearchParams(params);
  const selected=resolvePage(visible,page,actor.role);
  const {id:active,title,group,scoped:domainPage}=selected||{};
  const items=models.data||[];
  const routeDomain=link.get('domain');
  const model=items.find(item=>item.code===(routeDomain||domain))||(!routeDomain?items[0]:null);
  useEffect(()=>{const change=()=>{setRoute(currentRoute());toggle(false);};window.addEventListener('hashchange',change);return()=>window.removeEventListener('hashchange',change);},[]);
  const move=(id,details={},scope=model?.code)=>{
    const entries=scope?{domain:scope,...details}:details;
    const query=new URLSearchParams(entries).toString();
    const target=id+(query?'?'+query:'');
    location.hash=target;setRoute(target);toggle(false);
  };
  const masters=()=> <Masters mode={active} model={model} models={items} actor={actor} initialRecord={link.get('record')}
      initialMissing={link.get('missing')} onConsumeMissing={()=>{
        const next=new URLSearchParams(link);next.delete('missing');const target=active+(next.size?'?'+next:'');
        history.replaceState(history.state,'','#'+target);setRoute(target);
      }} branch={link.get('branch')} onBranch={code=>move('masters',code==null?{}:{branch:code})}
      onMaster={(code,scope)=>move('masters',{record:code},scope)} onCloseMaster={()=>move('masters')} onChanges={id=>move('changes',{change:id})}/>,
    changes=()=> <Changes model={model} models={items} actor={actor} initialChange={link.get('change')} title={title}
      worklist={lists[active]} onWorklist={v=>move(Object.keys(lists).find(k=>lists[k]===v))}
      onChange={id=>move(active,{change:id})} onCloseChange={()=>move(active)}
      onBatch={id=>move('batches',{batch:id})} onMaster={code=>move('masters',{record:code})}/>,
    imports=()=> <Imports model={model} actor={actor} batchesOnly={active==='batches'} initialBatch={link.get('batch')}
      onBatches={()=>move('batches')} onCloseBatch={()=>move(active)} onChange={id=>move('changes',{change:id})}/>;
  const slots={
    masters,lookup:masters,duplicates:masters,changes,prepare:changes,review:changes,imports,batches:imports,
    feed:()=> <PublicationFeed model={model}/>,
    quality:()=> <Quality model={model} actor={actor} runId={link.get('run')} batchId={link.get('batch')}
      onBatch={id=>move('quality',id?{run:link.get('run'),batch:id}:{run:link.get('run')})} onRun={id=>move('quality',id?{run:id}:{})}
      onMaster={code=>move('masters',{record:code})} onChange={id=>move('changes',{change:id})}/>,
    models:()=> <Models model={model} models={items} actor={actor} selected={link.get('version')}
      onSelect={version=>move('models',version?{version}:{})} pair={link.has('from')&&link.has('to')?{from:Number(link.get('from')),to:Number(link.get('to'))}:null}
      onCompare={(from,to)=>move('models',from&&to?{from,to}:{})} reload={code=>{bump(v=>v+1);move('models',{},code);}}/>,
    accounts:()=> <Accounts models={items} addons={addons}/>,
    addons:()=> <Addons addons={addons}/>,
    audit:()=> <Audit/>,
  };
  return <>
    <header className="topbar"><Button className="menu-toggle" text aria-label="切换导航" aria-controls="console-navigation" aria-expanded={expanded} onClick={()=>toggle(!expanded)}><Icon type="menu"/></Button>
      <Brand/><span className="edition">企业标准版</span>
      <div className="right"><span>{actor.username} · {roles[actor.role]}</span><Button text onClick={()=>setPassword(true)}>改密</Button><Button text onClick={logout}>退出</Button></div>
    </header>
    {expanded&&<button className="nav-scrim" aria-label="关闭导航" onClick={()=>toggle(false)}/>}
    <aside id="console-navigation" className={'sidebar'+(expanded?' open':'')} onKeyDown={e=>{if(e.key==='Escape')toggle(false);}}><h2>主数据管理</h2>
      <Nav className="business-nav" aria-label="业务导航" embeddable selectedKeys={active?[active]:[]} onSelect={keys=>move(keys[0])}>
        {visible.map(g=><Nav.Group key={g.group} label={g.group}>{g.items.map(item=><Nav.Item key={item.id}>{item.title}</Nav.Item>)}</Nav.Group>)}
      </Nav>
      <div className="nav-foot"><a href="https://www.zhuatech.cn/" target="_blank" rel="noreferrer">知华科技</a><br/>www.zhuatech.cn</div>
    </aside>
    <main className="workspace">
      <div style={{marginBottom:12,fontSize:13}}><a href="/handover.html" target="_blank" rel="noopener noreferrer">主数据跨系统编码查重</a></div>
      <Breadcrumb className="breadcrumb"><Breadcrumb.Item>主数据管理</Breadcrumb.Item>{group&&<Breadcrumb.Item>{group}</Breadcrumb.Item>}<Breadcrumb.Item>{title||'不可访问'}</Breadcrumb.Item></Breadcrumb>
      {domainPage && model && <div className="filters"><span>数据域</span>
        <Pick label="当前数据域" value={model.code} options={items.map(item=>({label:active==='models'?item.title+' · '+item.code:item.title,value:item.code}))}
          onChange={code=>{setDomain(code);move(active,{},code);}}/>
      </div>}
      <Failure error={models.error}/>
      {!selected?<Failure error="入口不存在或当前账号无访问权限，请从左侧导航选择。"/>:domainPage && !model ? models.loading?<Loading visible>正在加载数据域…</Loading>:
        <><Failure error={routeDomain?'当前账号无权访问链接中的数据域，或该数据域不存在':'没有可用的数据域'}/>
          {routeDomain && <Button onClick={()=>move(active)}>返回可用数据域</Button>}</> :
        <section key={active+'/'+(domainPage?model.code:'')}>{slots[active]()}</section>}
      <footer className="bottom">上海如静知华信息科技有限公司</footer>
    </main>
    {password&&<Password onClose={()=>setPassword(false)} onDone={logout}/>}
  </>;
}

function App(){
  const [auth,setAuth]=useState(Boolean(sessionStorage.getItem(tokenKey))),[tick,bump]=useState(0);
  const session=useQuery(auth?'/session':null,tick);
  useEffect(()=>{const expire=()=>setAuth(false);window.addEventListener('mdm-session-expired',expire);return()=>window.removeEventListener('mdm-session-expired',expire);},[]);
  async function logout(){
    try{await api('/logout',{method:'POST'});}catch{/* 本机始终清理会话。 */}
    sessionStorage.removeItem(tokenKey);setAuth(false);
  }
  return <ConfigProvider locale={zhCN}>
    {!auth?<Login onLogin={()=>{setAuth(true);bump(v=>v+1);}}/>:session.data&&!session.loading?
      <Console key={session.data.actor.username} session={session.data} logout={logout}/>:session.error?
        <div className="login-panel"><Failure error={session.error}/><Button onClick={()=>bump(v=>v+1)}>重试</Button><Button text onClick={logout}>返回登录</Button></div>:
        <div className="login-panel"><Loading visible>正在连接控制台…</Loading></div>}
  </ConfigProvider>;
}
createRoot(document.getElementById('root')).render(<App/>);
