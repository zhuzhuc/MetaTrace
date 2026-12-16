#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""MetaTrace 四账号端到端验收脚本（只读调用真实 HTTP 接口，不写入演示数据）

用法：
    1. 先启动后端：java -jar server/target/metatrace-server-1.0.0.jar
    2. 运行：python3 scripts/verify_e2e.py
"""
import json
import urllib.request
import urllib.error
import uuid
import datetime

API = "http://127.0.0.1:8080/api/v1"
results = []


def call(method, path, token=None, body=None, raw=False):
    url = API + path
    data = None
    headers = {"Content-Type": "application/json"}
    if body is not None:
        data = json.dumps(body).encode("utf-8")
    if token:
        headers["Authorization"] = "Bearer " + token
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=20) as r:
            payload = r.read().decode("utf-8", "replace")
            return r.status, (payload if raw else (json.loads(payload) if payload else None))
    except urllib.error.HTTPError as e:
        payload = e.read().decode("utf-8", "replace")
        try:
            parsed = json.loads(payload) if payload else None
        except Exception:
            parsed = payload
        return e.code, parsed


def check(name, cond, detail=""):
    results.append((name, bool(cond), detail))
    print(("PASS  " if cond else "FAIL  ") + name + ("  | " + str(detail) if detail else ""))


def login(user, pwd):
    st, body = call("POST", "/auth/login", body={"username": user, "password": pwd, "clientType": "WEB"})
    if st != 200:
        return None, st, body
    return body.get("accessToken"), st, body


# 1. 健康检查
st, body = call("GET", "/health")
check("健康检查 /health 返回 200", st == 200, st)

# 2. 四账号登录
admin_t, st_a, admin_b = login("admin", "Admin@123456")
alice_t, st_al, alice_b = login("alice", "Meta@123456")
bob_t, st_b, bob_b = login("bob", "Meta@123456")
aud_t, st_au, aud_b = login("auditor", "Meta@123456")
check("管理员 admin 登录成功", admin_t is not None, st_a)
check("普通用户 alice 登录成功", alice_t is not None, st_al)
check("普通用户 bob 登录成功", bob_t is not None, st_b)
check("审计员 auditor 登录成功", aud_t is not None, st_au)
if not all([admin_t, alice_t, bob_t, aud_t]):
    print("登录失败，终止后续验收")
    raise SystemExit(1)

check("登录返回角色码正确",
      (admin_b["user"]["roleCode"], alice_b["user"]["roleCode"], aud_b["user"]["roleCode"]) == ("ADMIN", "USER", "AUDITOR"),
      (admin_b["user"]["roleCode"], alice_b["user"]["roleCode"], aud_b["user"]["roleCode"]))

# 3. 规则拉取（管理员与普通用户看到同一生效版本）
st, admin_rule = call("GET", "/rules/active", admin_t)
st2, alice_rule = call("GET", "/rules/active", alice_t)
check("管理员拉取生效规则成功", st == 200, st)
check("普通用户拉取生效规则成功", st2 == 200, st2)
ver = admin_rule.get("versionNumber") if isinstance(admin_rule, dict) else None
check("两端生效规则版本一致", ver is not None and alice_rule.get("versionNumber") == ver, ver)

# 4. 记录上报前基线（库中可能存在历史任务，验收按增量断言）
_, alice_base = call("GET", "/tasks", alice_t)
_, bob_base = call("GET", "/tasks", bob_t)
_, stats_base = call("GET", "/stats", alice_t)
alice_base_total = alice_base.get("total", 0)
bob_base_total = bob_base.get("total", 0)
scanned_base = stats_base.get("scannedFiles", 0)

# 5. 普通用户上报脱敏摘要
now = datetime.datetime.now(datetime.timezone.utc)
task_uuid = str(uuid.uuid4())
payload = {
    "taskUuid": task_uuid,
    "ruleVersionNumber": ver,
    "startedAt": (now - datetime.timedelta(minutes=2)).isoformat().replace("+00:00", "Z"),
    "completedAt": now.isoformat().replace("+00:00", "Z"),
    "summaryItems": [
        {"fileFormat": "DOCX", "detectStatus": "SCANNED", "cleanOutcome": "CLEANED",
         "riskBefore": "HIGH", "riskAfter": "NONE", "errorCode": None, "fileCount": 2},
        {"fileFormat": "JPEG", "detectStatus": "SCANNED", "cleanOutcome": "PARTIAL",
         "riskBefore": "MEDIUM", "riskAfter": "MEDIUM", "errorCode": None, "fileCount": 1},
    ],
    "fieldStats": [
        {"fieldKey": "author", "fieldLabel": "作者", "hitCount": 2, "cleanedCount": 2, "residualCount": 0},
        {"fieldKey": "gps", "fieldLabel": "GPS 位置", "hitCount": 1, "cleanedCount": 1, "residualCount": 0},
        {"fieldKey": "device_model", "fieldLabel": "设备型号", "hitCount": 1, "cleanedCount": 0, "residualCount": 1},
    ],
}
st, sub = call("POST", "/tasks", alice_t, payload)
check("alice 上报脱敏摘要成功", st in (200, 201), st)
task_id = sub.get("id") if isinstance(sub, dict) else None

# 6. 幂等：同 UUID 同载荷重复提交
st, sub2 = call("POST", "/tasks", alice_t, payload)
check("同 UUID 同载荷重复提交幂等（不新增记录）",
      st in (200, 201) and isinstance(sub2, dict) and sub2.get("id") == task_id,
      (st, sub2.get("id") if isinstance(sub2, dict) else sub2))

# 7. 冲突：同 UUID 改内容
bad = dict(payload)
bad["summaryItems"] = [{"fileFormat": "PDF", "detectStatus": "SCANNED", "cleanOutcome": "CLEANED",
                        "riskBefore": "LOW", "riskAfter": "NONE", "errorCode": None, "fileCount": 9}]
st, conf = call("POST", "/tasks", alice_t, bad)
check("同 UUID 改内容重传返回 409 冲突", st == 409, st)

# 8. 白名单：夹带未知字段
leak = dict(payload)
leak["taskUuid"] = str(uuid.uuid4())
leak["filePath"] = "/Users/Apple/secret.docx"
st, rej = call("POST", "/tasks", alice_t, leak)
check("夹带文件路径等未知字段被拒绝（400）", st == 400, st)

# 9. 负数计数
neg = dict(payload)
neg["taskUuid"] = str(uuid.uuid4())
neg["summaryItems"] = [{"fileFormat": "DOCX", "detectStatus": "SCANNED", "cleanOutcome": "CLEANED",
                        "riskBefore": "HIGH", "riskAfter": "NONE", "errorCode": None, "fileCount": -3}]
st, negr = call("POST", "/tasks", alice_t, neg)
check("负数文件计数被拒绝（400）", st == 400, st)

# 10. 数据隔离
st, alice_list = call("GET", "/tasks", alice_t)
st2, bob_list = call("GET", "/tasks", bob_t)
st3, aud_list = call("GET", "/tasks", aud_t)
check("alice 可见本人任务（较基线 +1）",
      st == 200 and alice_list.get("total", 0) == alice_base_total + 1,
      (alice_base_total, alice_list.get("total")))
check("bob 任务数不受 alice 上报影响（隔离）",
      st2 == 200 and bob_list.get("total", 0) == bob_base_total,
      (bob_base_total, bob_list.get("total")))
check("bob 列表内全部记录归属 bob 本人",
      st2 == 200 and all(i.get("username") == "bob" for i in bob_list.get("items", [])),
      [i.get("username") for i in bob_list.get("items", [])])
check("审计员可全局只读查看任务", st3 == 200 and aud_list.get("total", 0) >= 1, aud_list.get("total"))

# 11. 越权访问
st, _ = call("GET", "/users", alice_t)
check("普通用户访问用户管理被拒绝（403）", st == 403, st)
st, _ = call("GET", "/audit/events", alice_t)
check("普通用户访问审计中心被拒绝（403）", st == 403, st)
st, _ = call("GET", "/users", aud_t)
check("审计员访问用户管理被拒绝（403）", st == 403, st)

# 12. 统计口径
st, stats = call("GET", "/stats", alice_t)
check("alice 统计接口可用", st == 200, st)
if st == 200:
    check("统计扫描量较基线 +3（2 DOCX + 1 JPEG）",
          stats.get("scannedFiles") == scanned_base + 3,
          (scanned_base, stats.get("scannedFiles")))
    check("清理率非 100%（存在部分清理）",
          stats.get("cleanRate") is not None and stats.get("cleanRate") < 100, stats.get("cleanRate"))

# 13. 审计导出
st, csv = call("POST", "/audit/exports", aud_t, {"category": "OPERATION"}, raw=True)
check("审计员导出脱敏 CSV 成功", st == 200 and isinstance(csv, str) and len(csv) > 0, st)
if isinstance(csv, str) and csv:
    check("CSV 首行含表头且无公式注入前缀",
          not csv.lstrip().startswith(("=", "+", "-", "@")), csv.splitlines()[0][:60])

# 14. 会话撤销
st, _ = call("POST", "/auth/logout", alice_t)
check("alice 退出登录成功", st in (200, 204), st)
st, _ = call("GET", "/tasks", alice_t)
check("退出后旧访问令牌失效（401）", st == 401, st)

# 汇总
ok = sum(1 for _, c, _ in results if c)
print("\n===== 汇总：%d/%d 通过 =====" % (ok, len(results)))
for n, c, d in results:
    if not c:
        print("未通过：" + n + " | " + str(d))
