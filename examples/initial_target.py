"""上海如静知华信息科技有限公司 · 首次复制的 SQLite 接收示例，不提前向业务查询暴露部分档案。"""
import json


def setup(db):
    db.execute("""CREATE TABLE IF NOT EXISTS initial_copy(
        origin TEXT, domain TEXT, account TEXT NOT NULL, run_id TEXT NOT NULL, cutoff INTEGER NOT NULL,
        applied INTEGER NOT NULL, receipt TEXT, ready INTEGER NOT NULL, PRIMARY KEY(origin,domain))""")
    db.execute("""CREATE TABLE IF NOT EXISTS initial_stage(
        origin TEXT, domain TEXT, code TEXT, event_id INTEGER, snapshot TEXT, PRIMARY KEY(origin,domain,code))""")


def accept_initial(db, origin, domain, username, batch):
    """先在目标库提交整页和回执号，再由调用方上报；重复领取同页不重复写入。"""
    setup(db)
    progress = batch["progress"]
    run, cutoff, applied = (progress[k] for k in ("runId", "cutoff", "applied"))
    scope = (origin, domain)
    with db:
        # 同一个目标库的多个进程不能交错创建或切换数据集。
        db.execute("BEGIN IMMEDIATE")
        local = db.execute("""SELECT account,run_id,cutoff,applied,receipt,ready FROM initial_copy
            WHERE origin=? AND domain=?""", scope).fetchone()
        if local and local[:3] != (username, run, cutoff):
            raise ValueError("目标库绑定了其他订阅任务，不覆盖既有数据")
        if progress["complete"]:
            if not local or not local[5] or local[3] != applied:
                raise ValueError("上游已完成首次复制，但本地没有对应的完整基线")
            return
        receipt, items = batch["receipt"], batch["items"]
        if not receipt:
            raise ValueError("首次复制缺少回执")
        if local and local[4] == receipt:
            return
        if (local and (local[5] or local[3] != applied)) or (not local and applied != 0):
            raise ValueError("本地进度与上游不符，不能跳过早期页面")
        if not local:
            if any(db.execute("SELECT 1 FROM "+table+" WHERE origin=? AND domain=? LIMIT 1",scope).fetchone()
                   for table in ("golden","processed")):
                raise ValueError("首次复制需要空目标域，不覆盖先前接入的数据")
            db.execute("INSERT INTO initial_copy VALUES(?,?,?,?,?,0,NULL,0)", (*scope, username, run, cutoff))
        for item in items:
            if (item["domain"] != domain or not item["code"] or not isinstance(item["eventId"], int)
                    or not 0 < item["eventId"] <= cutoff):
                raise ValueError("快照行不属于本域或超过截点")
            db.execute("INSERT INTO initial_stage VALUES(?,?,?,?,?)",
                       (*scope, item["code"], item["eventId"], json.dumps(item, ensure_ascii=False)))
        if batch["lastPage"]:
            db.execute("""INSERT INTO golden(origin,domain,code,event_id,snapshot)
                SELECT origin,domain,code,event_id,snapshot FROM initial_stage WHERE origin=? AND domain=?""",scope)
            db.execute("DELETE FROM initial_stage WHERE origin=? AND domain=?",scope)
        db.execute("""UPDATE initial_copy SET applied=?,receipt=?,ready=? WHERE origin=? AND domain=?""",
                   (applied+len(items),receipt,int(batch["lastPage"]),*scope))


def check_delta(db,origin,domain,username,confirmed):
    """错误地换用空目标库时，不凭上游游标断言旧数据已落地。兼容旧版按事件接收的目标库。"""
    setup(db)
    scope=(origin,domain)
    row=db.execute("SELECT account,cutoff,ready FROM initial_copy WHERE origin=? AND domain=?",scope).fetchone()
    if row and (row[0] != username or not row[2]):
        raise ValueError("目标库的初始化未完成或订阅账号不一致")
    high=db.execute("SELECT COALESCE(MAX(event_id),0) FROM processed WHERE origin=? AND domain=?",scope).fetchone()[0]
    if confirmed > max(high, row[1] if row else 0):
        raise ValueError("上游已确认的位置超过本地记录；恢复目标库或使用新订阅账号重新初始化")
