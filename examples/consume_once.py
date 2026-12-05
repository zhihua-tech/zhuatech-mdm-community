"""上海如静知华信息科技有限公司 · https://www.zhuatech.cn/
一次领取、一笔目标事务、一张回执。示例接收端只保存已发布的档案快照。
"""
import argparse
from contextlib import closing
import getpass
import json
import sqlite3
import urllib.parse
import urllib.request
from initial_target import accept_initial, check_delta


class NoRedirect(urllib.request.HTTPRedirectHandler):
    """访问地址由运维提供；不将登录信息转发给重定向目标。"""

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def setup_target(db):
    db.execute("""CREATE TABLE IF NOT EXISTS processed(
        origin TEXT, domain TEXT, event_id INTEGER, PRIMARY KEY(origin,domain,event_id))""")
    db.execute("""CREATE TABLE IF NOT EXISTS golden(
        origin TEXT, domain TEXT, code TEXT, event_id INTEGER, snapshot TEXT,
        PRIMARY KEY(origin,domain,code))""")


def apply_batch(db, origin, domain, events):
    """去重凭据与档案写入同一事务；保留停用状态和合并去向。"""
    setup_target(db)
    with db:
        for item in events:
            if item["domain"] != domain or not isinstance(item["eventId"], int) or not item["code"]:
                raise ValueError("事件不属于当前域或缺少编码")
            event_id = item["eventId"]
            inserted = db.execute("""INSERT INTO processed VALUES(?,?,?)
                ON CONFLICT(origin,domain,event_id) DO NOTHING""", (origin, domain, event_id))
            if inserted.rowcount:
                db.execute("""INSERT INTO golden VALUES(?,?,?,?,?) ON CONFLICT(origin,domain,code)
                    DO UPDATE SET event_id=excluded.event_id,snapshot=excluded.snapshot
                    WHERE excluded.event_id>golden.event_id""",
                           (origin, domain, item["code"], event_id, json.dumps(item, ensure_ascii=False)))


def main():
    parser = argparse.ArgumentParser(description="领取并应用一批 MDM 发布事件至本地 SQLite")
    for key in ("url", "domain", "username", "database"):
        parser.add_argument("--" + key, required=True)
    parser.add_argument("--initialize", action="store_true",help="先领取一页固定截点的初始档案；重复执行直到全部确认")
    parser.add_argument("--limit",type=int,default=50,help="每批编码或事件数（1 至 200）")
    args = parser.parse_args()
    if not 1 <= args.limit <= 200:
        parser.error("每批限 1 至 200 条")
    origin = args.url.rstrip("/")
    url = urllib.parse.urlsplit(origin)
    if (not url.hostname or url.username or url.password or url.query or url.fragment
            or not (url.scheme == "https" or url.scheme == "http" and url.hostname in ("localhost", "127.0.0.1", "::1"))):
        parser.error("远程接口必须使用 HTTPS；URL 不得含账号、密码、查询参数或片段")
    domain = args.domain.upper()
    query = "?" + urllib.parse.urlencode({"domain": domain})
    opener = urllib.request.build_opener(NoRedirect)
    token = None

    def post(path, data):
        headers = {"Content-Type": "application/json"}
        if token:
            headers["Authorization"] = "Bearer " + token
        req = urllib.request.Request(origin + "/api" + path, method="POST", headers=headers,
                                     data=json.dumps(data).encode() if data is not None else b"")
        with opener.open(req, timeout=25) as res:
            raw = res.read()
            return json.loads(raw) if raw else None

    token = post("/login", {"username": args.username, "password": getpass.getpass("订阅账号密码：")})["token"]
    try:
        root = "/integrations/feed" + ("/initial" if args.initialize else "")
        page = post(root+"/poll" + query+"&limit="+str(args.limit), None)
        path = root+"/receipt" + query
        try:
            with closing(sqlite3.connect(args.database)) as db:
                setup_target(db)
                if args.initialize:
                    accept_initial(db,origin,domain,args.username,page)
                else:
                    check_delta(db,origin,domain,args.username,page["confirmedCursor"])
                    apply_batch(db, origin, domain, page["items"])
        except (KeyError, ValueError, sqlite3.Error) as exc:
            code = "TARGET_UNAVAILABLE" if isinstance(exc, sqlite3.Error) else "DATA_INVALID"
            if page.get("receipt"):
                post(path, {"receipt": page["receipt"], "result": code})
            raise
        if not page["receipt"]:
            print("首次复制已完成，可切换增量模式" if args.initialize else "没有待处理事件")
            return
        result = post(path, {"receipt": page["receipt"], "result": "APPLIED"})
        if args.initialize:
            print(f"首次复制累计 {result['applied']} 条，截点 {result['cutoff']}，"+
                  ("已完成，可切换增量模式" if result["complete"] else "请继续领取初始化页面"))
        else:
            print(f"目标库已提交，本批 {len(page['items'])} 条，已确认游标 {result['confirmedCursor']}")
    finally:
        post("/logout", None)


if __name__ == "__main__":
    main()
