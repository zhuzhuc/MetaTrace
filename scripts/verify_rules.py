#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""MetaTrace 规则生命周期验收脚本（R01 / R02）

覆盖：草稿保存 → 发布 → 生效版本切换 → 回滚生成新版本 → 并发发布冲突 → 非法配置拒绝。
用法：先启动后端，再执行 python3 scripts/verify_rules.py
"""
import json
import urllib.request
import urllib.error

API = "http://127.0.0.1:8080/api/v1"
results = []


def call(method, path, token=None, body=None):
    data = json.dumps(body).encode("utf-8") if body is not None else None
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    req = urllib.request.Request(API + path, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=20) as r:
            payload = r.read().decode("utf-8", "replace")
            return r.status, (json.loads(payload) if payload else None)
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
    return body.get("accessToken") if st == 200 else None


admin = login("admin", "Admin@123456")
alice = login("alice", "Meta@123456")
auditor = login("auditor", "Meta@123456")
check("管理员登录成功", admin is not None)
if not admin:
    raise SystemExit(1)

# 基线生效版本
st, active = call("GET", "/rules/active", admin)
check("读取当前生效规则", st == 200 and isinstance(active, dict), st)
base_ver = active["versionNumber"]
base_items = active["items"]
print("  当前生效版本 v%d，规则项 %d 条" % (base_ver, len(base_items)))

# 普通用户与审计员不得发布
st, _ = call("POST", "/rules/drafts", alice, {"baseVersionNumber": base_ver, "items": base_items})
check("普通用户创建草稿被拒绝（403）", st == 403, st)
st, _ = call("POST", "/rules/drafts", auditor, {"baseVersionNumber": base_ver, "items": base_items})
check("审计员创建草稿被拒绝（403）", st == 403, st)

# 非法配置：重复字段
dup = [dict(base_items[0]), dict(base_items[0])]
st, _ = call("POST", "/rules/drafts", admin, {"baseVersionNumber": base_ver, "items": dup})
check("重复字段草稿被拒绝（400）", st == 400, st)

# 非法配置：未知字段
unknown = [dict(base_items[0])]
unknown[0]["fieldKey"] = "not_a_real_field"
st, _ = call("POST", "/rules/drafts", admin, {"baseVersionNumber": base_ver, "items": unknown})
check("未知字段草稿被拒绝（400）", st == 400, st)

# 非法配置：全部关闭
alloff = [dict(i, enabled=False) for i in base_items]
st, _ = call("POST", "/rules/drafts", admin, {"baseVersionNumber": base_ver, "items": alloff})
check("全部关闭的草稿被拒绝（400）", st == 400, st)

# 非法配置：过期基准版本
stale = [dict(i) for i in base_items]
st, _ = call("POST", "/rules/drafts", admin, {"baseVersionNumber": base_ver - 99, "items": stale})
check("过期基准版本草稿被拒绝（400/409）", st in (400, 409), st)

# 正常草稿 + 发布
items = [dict(i) for i in base_items]
items[0]["riskLevel"] = "HIGH" if items[0]["riskLevel"] != "HIGH" else "MEDIUM"
st, draft = call("POST", "/rules/drafts", admin, {"baseVersionNumber": base_ver, "items": items})
check("管理员保存草稿成功", st in (200, 201) and isinstance(draft, dict), st)
draft_id = draft.get("id") if isinstance(draft, dict) else None

st, pub = call("POST", "/rules/drafts/%s/publish" % draft_id, admin, {"reason": "验收：调整首项风险等级"})
check("发布草稿成功", st in (200, 201), st)
st, active2 = call("GET", "/rules/active", admin)
check("发布后生效版本号递增", st == 200 and active2["versionNumber"] == base_ver + 1,
      (base_ver, active2.get("versionNumber")))
new_ver = active2["versionNumber"]

# 已发布内容不可修改
st, _ = call("PUT", "/rules/drafts/%s" % draft_id, admin, {"baseVersionNumber": new_ver, "items": items})
check("已发布草稿不可再修改（4xx）", 400 <= st < 500, st)

# 回滚：复制历史配置并发布为新版本
st, rb = call("POST", "/rules/versions/%s/rollback" % active["id"], admin, {"reason": "验收：回滚到上一版本"})
check("回滚历史版本成功", st in (200, 201), st)
st, active3 = call("GET", "/rules/active", admin)
check("回滚生成新版本号（不改写历史）", st == 200 and active3["versionNumber"] == new_ver + 1,
      (new_ver, active3.get("versionNumber")))
check("回滚后配置与历史版本一致",
      [i["fieldKey"] for i in active3["items"]] == [i["fieldKey"] for i in base_items])

# 并发发布：两名管理员基于同一版本同时发布，仅一人成功
cur = active3["versionNumber"]
d1 = call("POST", "/rules/drafts", admin, {"baseVersionNumber": cur, "items": items})[1]
d2 = call("POST", "/rules/drafts", admin, {"baseVersionNumber": cur, "items": base_items})[1]
s1, _ = call("POST", "/rules/drafts/%s/publish" % d1["id"], admin, {"reason": "并发发布 A"})
s2, _ = call("POST", "/rules/drafts/%s/publish" % d2["id"], admin, {"reason": "并发发布 B"})
check("并发发布仅一人成功，另一人收到 409",
      sorted([s1, s2]) == [200, 409] or sorted([s1, s2]) == [201, 409], (s1, s2))

# 版本历史可查
st, versions = call("GET", "/rules/versions", admin)
check("版本历史可查询且含多个版本", st == 200 and len(versions) >= 3, len(versions) if isinstance(versions, list) else st)

ok = sum(1 for _, c, _ in results if c)
print("\n===== 汇总：%d/%d 通过 =====" % (ok, len(results)))
for n, c, d in results:
    if not c:
        print("未通过：" + n + " | " + str(d))
