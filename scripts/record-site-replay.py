"""Validate the two single-method Android reports, then export redacted evidence by update key."""
import argparse
from collections import Counter
import csv
import importlib.util
import io
import json
from pathlib import Path
import tempfile

spec = importlib.util.spec_from_file_location("site_isolation", Path(__file__).with_name("site-isolation.py"))
gate = importlib.util.module_from_spec(spec)
spec.loader.exec_module(gate)
LEDGER = gate.ROOT / "docs/superpowers/plans/2026-12-21-raven-rust-capabilities.csv"
BASE = gate.ROOT / "app/src/main/assets/site-base-index.json"
PILOT = {
    ("mangacopy", "首页与频道", "正常"): "feed",
    ("mangacopy", "目录", "正常"): "directory",
    ("asmr100", "目录", "正常"): "directory",
    ("mangacopy", "图集与看图", "正常"): "gallery",
    ("copynovel", "小说正文与章节", "正常"): "novel",
    ("hanime1", "视频详情与播放", "正常"): "video",
    **{(site, "搜索", scenario): "search" for site in ("mangacopy", "copynovel", "asmr100", "hanime1")
       for scenario in ("正常", "错误")},
}
RESULTS = {
    "feed": "最新列表前两页和游标与基础包一致",
    "directory": "目录条目和跳转目标与基础包一致",
    "gallery": "章节图集详情与基础包一致",
    "novel": "作品详情和分卷信息与基础包一致",
    "video": "详情和播放地址与基础包一致",
    "search": "固定查询的搜索结果与基础包一致",
    "linkResolver": "宿主解析同站链接与基础包一致",
    "feed-429": "默认列表 HTTP 429 与基础包均返回 RateLimited，重试提示一致",
    "feed-503": "默认列表 HTTP 503 与基础包均返回 Network",
}


def events(report):
    """Only accept one observation per status 2 between a method start and completion."""
    active = False
    pending = None
    for line in report.splitlines():
        if line.startswith("INSTRUMENTATION_STATUS: ravenReplay"):
            name, _, payload = line.partition("=")
            if not active or pending or name.split(": ")[1] not in {"ravenReplay", "ravenReplayBlocked"}:
                raise ValueError("Unscoped or duplicate replay observation")
            pending = name.endswith("Blocked"), payload.split("|")
        elif line.startswith("INSTRUMENTATION_STATUS_CODE: "):
            status = int(line.split(": ")[1])
            if status == 2 and pending:
                yield pending
                pending = None
            elif status in (0, 1) and not pending and active == (status == 0):
                active = status == 1
            else:
                raise ValueError("Invalid replay status sequence")
    if active or pending:
        raise ValueError("Incomplete replay stream")


def blocked_reason(fields):
    reference, result, base, worker, host = fields
    allowed = {"null", "Network", "RateLimited", "AuthRequired", "Forbidden", "RegionRestricted", "NotFound",
               "QuotaExceeded", "ParseError", "TruncatedCatalog", "TlsError", "Unsupported"}
    if reference not in allowed or result not in allowed:
        raise ValueError("Unknown replay exception type")
    if "AuthRequired" in (reference, result):
        reason = "登录门槛阻止错码验证，需获授权的隔离测试会话"
    elif base == "0" or worker == host == "0":
        reason = "未触达受控响应，需核对请求入口后重测"
    elif worker == "0":
        reason = "只有宿主收到受控响应，需定位工作进程未发出请求的原因"
    else:
        reason = "未证实预期错误映射，需核对异常类型、站点和重试提示"
    return f"{reason}。基础/更新异常 {reference}/{result}，基础/工作进程/宿主请求数 {base}/{worker}/{host}"


def observations(pilot, full, index):
    if index["schemaVersion"] != 3:
        raise ValueError("Expected the v3 package manifest")
    gate.check_report(pilot, [gate.METHODS[-1]])
    baseline = gate.publish_sites.parse_index(BASE.read_bytes())
    unblocked = gate.check_replay(full, index, baseline)
    packages = {row["id"]: row for row in index["entries"] if row["status"] == "active"}
    rows = {}
    for group, report in (("pilot", pilot), ("all", full)):
        for blocked, fields in events(report):
            site, capability, scenario, entry, *data = fields
            key = site, capability, scenario
            if key in rows or site not in packages or "entry" not in packages[site]:
                raise ValueError(f"Invalid or duplicate package key {key}")
            if group == "pilot" and (blocked or PILOT.get(key) != entry):
                raise ValueError(f"Unexpected pilot key {key}")
            package = packages[site]
            version = 99 if group == "pilot" else package["version"]
            if blocked:
                engine = fallback = "未测"
                detail = blocked_reason(data)
            else:
                engine, fallback, digest = data
                if digest != package["sha256"]:
                    raise ValueError(f"Wrong DEX digest for {site}")
                valid = {("APK-host", "0"), ("kotlin-dex", "0")}
                if scenario == "错误":
                    valid.add(("kotlin-dex+APK", "1"))
                if (engine, fallback) not in valid:
                    raise ValueError(f"Unexpected dispatch for {key}")
                detail = RESULTS[entry]
                if scenario == "错误" and entry == "search":
                    detail = "搜索 HTTP 503 的异常类型与基础包一致"
                elif scenario == "错误" and entry == "linkResolver":
                    detail = "基础包和更新后均拒绝异站域名"
                if fallback == "1":
                    detail += "，工作进程调用后由宿主回退处理"
            rows[key] = [group, version, entry, engine, fallback, package["sha256"], "受阻" if blocked else "已核验", detail]
        if group == "pilot" and rows.keys() != PILOT.keys():
            raise ValueError(f"Missing pilot keys {sorted(PILOT.keys() - rows.keys())}")
    if unblocked != all(row[-2] == "已核验" for row in rows.values()):
        raise ValueError("Blocked status mismatch")
    return rows


def pending_reason(capability, scenario):
    if scenario == "未授权":
        return "未回放访问被拒", "注入空会话或过期会话，验证拒绝访问且不写入"
    if capability in {"账号写入", "登录与验证", "账号收藏夹"}:
        return "未覆盖签名更新后的账号流程", "需获授权的隔离测试账号或本地会话夹具，核对鉴权、回执与失败后的状态"
    if capability == "旧缓存" or scenario == "旧缓存":
        return "未预置旧版缓存", "准备升级前快照，核对更新后的读取、过期和失败恢复"
    if capability == "评论":
        return "未对照签名更新后的评论接口", "准备本地评论页与异常响应，涉及写入时使用隔离测试会话"
    if capability in {"限流", "错误"} and scenario == "正常":
        return "默认列表仅注入错误响应", "另用成功页验证未触发限流或异常分支"
    if scenario == "错误":
        return "缺少该入口的异常对照", "为此入口注入失败响应，比较异常类型、回退和状态"
    return "缺少该入口的成功对照", "使用同一有效输入核对完整返回值、调用路径与回退次数"


def csv_bytes(rows, newline="\n"):
    text = io.StringIO(newline="")
    csv.writer(text, quoting=csv.QUOTE_ALL, lineterminator=newline).writerows(rows)
    return text.getvalue().encode("utf-8")


def export(pilot, full, index, output, update_ledger=False, ledger=LEDGER):
    raw = [path.read_bytes() for path in (pilot, full, index)]
    manifest = gate.publish_sites.parse_index(raw[2])
    observed = observations(raw[0].decode("utf-8-sig"), raw[1].decode("utf-8-sig"), manifest)
    original = ledger.read_bytes()
    lines = original.splitlines(keepends=True)
    rows = list(csv.DictReader(io.StringIO(original.decode("utf-8-sig"), newline=""), strict=True))
    keys = [(r["siteId"], r["能力"], r["插件来源"], r["场景"]) for r in rows]
    if len(keys) != len(set(keys)) or len(rows) + 1 != len(lines):
        raise ValueError("Expected unique ledger keys with one physical line per CSV record")
    columns = ["siteId", "分组", "能力", "插件来源", "场景"]
    evidence = [[*columns, "批次", "更新版本", "入口", "执行引擎", "回退次数", "包SHA256", "结论", "范围"]]
    pending = [[*columns, "未覆盖原因", "所需证据"]]
    reference = output.resolve() / "replay.csv"
    reference = reference.relative_to(gate.ROOT).as_posix() if reference.is_relative_to(gate.ROOT) else reference.name
    for number, ((site, capability, source, scenario), row) in enumerate(zip(keys, rows), 1):
        if source != "update":
            continue
        key = site, capability, scenario
        identity = [row[field] for field in columns]
        if key not in observed:
            pending.append([*identity, *pending_reason(capability, scenario)])
            continue
        data = observed[key]
        evidence.append([*identity, *data])
        link = f"{reference}#L{len(evidence)}"
        if not update_ledger or link in row["证据"].split(" | "):
            continue
        _, version, entry, engine, fallback, _, verdict, detail = data
        if row["执行引擎"] != "未测":
            prior = f"历史记录 {row['实际']}，引擎 {row['执行引擎']}，回退 {row['是否回退']}"
            row["备注"] = " | ".join(filter(None, (row["备注"], prior)))
        row["实际"] = f"离线测试签名 v{version} {entry} {verdict}，{detail}"
        row["执行引擎"], row["是否回退"] = engine, fallback
        row["证据"] = link if row["证据"] in ("", "待提供") else row["证据"] + " | " + link
        ending = lines[number][len(lines[number].rstrip(b"\r\n")):]
        lines[number] = csv_bytes([row.values()]).rstrip(b"\n") + ending
    if len(evidence) - 1 != len(observed):
        raise ValueError("Replay evidence has no matching update key in the ledger")
    files = {"replay.csv": csv_bytes(evidence), "pending.csv": csv_bytes(pending)}
    summary = {
        "methods": {"pilot": gate.METHODS[-1], "all": gate.METHODS[1]},
        "revision": manifest["revision"], "indexWorkerSha256": manifest["workerSha256"],
        "inputSha256": dict(zip(("pilot", "all", "index"), map(gate.digest, raw))),
        "outputSha256": {name: gate.digest(body) for name, body in files.items()},
        "counts": dict(Counter(row[-2] for row in observed.values()), 未覆盖=len(pending) - 1),
        "byMethod": {name: dict(Counter(row[-2] for row in observed.values() if row[0] == name))
                     for name in ("pilot", "all")},
        "engines": dict(Counter(row[3] for row in observed.values() if row[-2] == "已核验")),
    }
    files["batch.json"] = (json.dumps(summary, ensure_ascii=False, indent=2) + "\n").encode("utf-8")
    output.mkdir(parents=True, exist_ok=True)
    for name, body in files.items():
        path = output / name
        if path.exists() and path.read_bytes() != body:
            raise ValueError(f"Existing evidence differs in {name}, use another batch directory")
    for name, body in files.items():
        (output / name).write_bytes(body)
    if update_ledger and b"".join(lines) != original:
        if ledger.read_bytes() != original:
            raise ValueError("Ledger changed while preparing evidence")
        with tempfile.NamedTemporaryFile(dir=ledger.parent, delete=False) as stage:
            stage.write(b"".join(lines))
        Path(stage.name).replace(ledger)
    print(summary["counts"])
    return summary


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    for name in ("pilot", "all", "index", "output"):
        cli.add_argument("--" + name, type=Path, required=True)
    cli.add_argument("--update-ledger", action="store_true", help="write only observed update keys, preserving prior evidence")
    args = cli.parse_args()
    export(args.pilot, args.all, args.index, args.output, args.update_ledger)
