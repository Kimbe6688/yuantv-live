#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
YuanTV · 无分类直播源自动分组原型（可直接跑）

把「一堆频道、没有任何 #genre# / group-title」的 TXT 或 M3U 源，
按频道名规则在 App 内部分组，输出：
  out/groups.txt    带 #genre# 的 DIYP/TXT 源，可直接喂给 DIYP 类播放器
  out/channels.json 分组后的结构化数据，供 Android App 直接使用
  out/report.txt    分组统计、未匹配频道、省份推断依据

用法：
  python3 classifier.py demo_channels.txt
  python3 classifier.py 我的源.txt --province 山西 --overrides overrides.json
  python3 classifier.py 我的源.m3u --rules rules.json --out-dir out
"""

import argparse
import json
import re
import sys
from collections import Counter, OrderedDict
from pathlib import Path

HERE = Path(__file__).resolve().parent

PROVINCES = [
    "北京", "天津", "河北", "山西", "内蒙古", "辽宁", "吉林", "黑龙江",
    "上海", "江苏", "浙江", "安徽", "福建", "江西", "山东", "河南",
    "湖北", "湖南", "广东", "广西", "海南", "重庆", "四川", "贵州",
    "云南", "西藏", "陕西", "甘肃", "青海", "宁夏", "新疆",
]

# 频道名里的技术尾巴，合并同名多线路前先剥掉
NOISE = re.compile(
    r"(?i)(HD|FHD|UHD|SD|高清|超清|标清|流畅|蓝光|50\s*FPS|60\s*FPS|"
    r"HEVC|H\.?264|H\.?265|AVS\+?|AAC|IPV6|HLS|RTMP|直播|频道|台标|"
    r"综合|新闻|财经|综艺|体育|影视|纪录|科教|戏曲|少儿|音乐|农业|军事|法治)"
)
SPACE = re.compile(r"[\s_\-]+")


def canonical(name: str) -> str:
    """归一化频道名，用于合并同名多线路、作为手动覆盖的 key。"""
    s = NOISE.sub(" ", name)
    s = re.sub(r"(?i)CCTV[\s_\-]*(\d+)", r"CCTV-\1", s)
    s = re.sub(r"(?i)央视[\s_\-]*(\d+)", r"CCTV-\1", s)
    s = SPACE.sub(" ", s).strip(" -_")
    return s or name.strip()


def is_url(s: str) -> bool:
    return "://" in s


def parse_txt(text: str):
    """解析 TXT：频道名,URL（URL 用 # 分隔多线路，$ 后可带线路名）。"""
    items, hint = [], ""
    for raw in text.splitlines():
        line = raw.strip()
        if not line:
            continue
        if "#genre#" in line:
            hint = line.split(",")[0].strip().rstrip("_0123456789")
            continue
        if line.startswith("#EXTINF") or line.startswith("#EXTM3U"):
            continue
        if "," not in line:
            continue
        name, url = line.split(",", 1)
        name, url = name.strip(), url.strip()
        if not name or not is_url(url):
            continue
        items.append({"name": name, "urls": [u.strip() for u in url.split("#") if u.strip()], "hint": hint})
    return items


def parse_m3u(text: str):
    """解析 M3U：#EXTINF 属性 + 下一行 URL。group-title 只作为可选 hint。"""
    items, pending = [], None
    for raw in text.splitlines():
        line = raw.strip()
        if not line:
            continue
        if line.startswith("#EXTINF"):
            m = re.search(r'group-title="([^"]*)"', line)
            tvg = re.search(r'tvg-name="([^"]*)"', line)
            display = line.rsplit(",", 1)[-1].strip() if "," in line else ""
            pending = {
                "name": display or (tvg.group(1) if tvg else ""),
                "hint": m.group(1).strip() if m else "",
            }
            continue
        if line.startswith("#"):
            continue
        if pending and is_url(line):
            items.append({"name": pending["name"], "urls": [line], "hint": pending["hint"]})
            pending = None
    return items


def detect(text: str) -> str:
    if "#EXTM3U" in text or re.search(r"^#EXTINF", text, re.M):
        return "m3u"
    return "txt"


def guess_province(names) -> tuple:
    c = Counter()
    for n in names:
        for p in PROVINCES:
            if p in n:
                c[p] += 1
    if not c:
        return "", []
    top = c.most_common()
    best, hits = top[0]
    # 样本太少或出现平局（如「湖南卫视」+「山西影视」各 1 次）时不猜，
    # 否则会把外省卫视误当成本省。让用户用 --province 手动指定。
    if hits < 2 or (len(top) > 1 and top[1][1] == hits):
        return "", top[:5]
    return best, top[:5]


def merge(items):
    """同名频道合并成一个频道的多条线路，保持首次出现顺序。"""
    merged = OrderedDict()
    for it in items:
        key = canonical(it["name"])
        if key not in merged:
            merged[key] = {"name": it["name"], "clean": key, "urls": [], "hint": it.get("hint", "")}
        for u in it["urls"]:
            if u not in merged[key]["urls"]:
                merged[key]["urls"].append(u)
        # 已有分组信息时优先信任源自带分组
        if it.get("hint") and not merged[key]["hint"]:
            merged[key]["hint"] = it["hint"]
    return list(merged.values())


def classify(ch, rules, province, overrides, groups):
    name, clean = ch["name"], ch["clean"]
    for key in (name, clean):
        if key in overrides:
            g = overrides[key]
            return (g if g in groups else "其他"), "override"
    if ch.get("hint") and ch["hint"] in groups:
        return ch["hint"], "source-hint"
    if province and province in name and not re.search(r"(?i)(CCTV|央视|中央电视|总台)", name):
        return "本省", "province"
    for r in sorted(rules, key=lambda x: x.get("priority", 100)):
        if not r.get("enabled", True):
            continue
        if r.get("special") == "province":
            continue
        if re.search(r["pattern"], name, re.I):
            return r["group"], "rule:" + r["group"]
    return "其他", "fallback"


def build(text, rules_path=None, province_arg=None, overrides_path=None):
    cfg = json.loads((rules_path or HERE / "rules.json").read_text(encoding="utf-8"))
    groups = cfg["groups"]
    overrides = {}
    if overrides_path and Path(overrides_path).exists():
        overrides = {
            k: v for k, v in json.loads(Path(overrides_path).read_text(encoding="utf-8")).items()
            if not k.startswith("_")
        }

    fmt = detect(text)
    items = parse_m3u(text) if fmt == "m3u" else parse_txt(text)
    if not items:
        raise SystemExit("没有解析到任何频道，请检查源文件格式（TXT 需为「频道名,URL」）。")

    guessed, ranking = guess_province([i["name"] for i in items])
    province = "" if province_arg == "none" else (province_arg or (guessed if cfg.get("province") == "auto" else cfg.get("province", "")))
    channels = merge(items)

    buckets = OrderedDict((g, []) for g in groups)
    for ch in channels:
        g, by = classify(ch, cfg["rules"], province, overrides, groups)
        ch["group"], ch["matchedBy"] = g, by
        buckets.setdefault(g, []).append(ch)

    return {
        "format": fmt,
        "province": province,
        "provinceRanking": [{"name": p, "hits": n} for p, n in ranking],
        "groups": [{"name": g, "channels": cs} for g, cs in buckets.items() if cs],
        "stats": {
            "rawLines": len(items),
            "channels": len(channels),
            "byGroup": {g: len(cs) for g, cs in buckets.items()},
            "fallback": sum(1 for c in channels if c["group"] == "其他"),
        },
    }


def write_outputs(result, out_dir: Path):
    out_dir.mkdir(parents=True, exist_ok=True)

    # 1) DIYP 可用的 TXT
    lines = []
    for g in result["groups"]:
        lines.append(f"{g['name']},#genre#")
        for c in g["channels"]:
            lines.append(f"{c['name']},{'#'.join(c['urls'])}")
    (out_dir / "groups.txt").write_text("\n".join(lines) + "\n", encoding="utf-8")

    # 2) 结构化数据
    (out_dir / "channels.json").write_text(
        json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8"
    )

    # 3) 报告
    s = result["stats"]
    rep = [
        f"输入格式      : {result['format']}",
        f"原始条目      : {s['rawLines']}",
        f"合并后频道    : {s['channels']}",
        f"本省推断      : {result['province'] or '未推断/已关闭'}",
        "省份命中排名  : " + (", ".join(f"{r['name']}={r['hits']}" for r in result["provinceRanking"]) or "无"),
        "分组统计      : " + ", ".join(f"{k}={v}" for k, v in s["byGroup"].items() if v),
        f"未匹配(兜底)  : {s['fallback']}",
        "",
        "未匹配频道（建议补规则或手动改组）：",
    ]
    rep += ["  - " + c["name"] for g in result["groups"] if g["name"] == "其他" for c in g["channels"]]
    (out_dir / "report.txt").write_text("\n".join(rep) + "\n", encoding="utf-8")
    return out_dir


def main():
    ap = argparse.ArgumentParser(description="无分类直播源自动分组")
    ap.add_argument("source", help="TXT / M3U 源文件路径")
    ap.add_argument("--rules", help="规则表 JSON，默认 rules.json")
    ap.add_argument("--province", help="指定本省，如 山西；填 none 关闭本省分组")
    ap.add_argument("--overrides", help="手动改组覆盖表 JSON")
    ap.add_argument("--out-dir", default="out", help="输出目录")
    a = ap.parse_args()

    src = Path(a.source)
    if not src.exists():
        raise SystemExit(f"找不到源文件：{src}")
    text = src.read_text(encoding="utf-8-sig", errors="replace")
    result = build(text, a.rules, a.province, a.overrides)
    out = write_outputs(result, Path(a.out_dir))
    print(f"输入 {result['format']} / {result['stats']['channels']} 个频道 / 本省={result['province'] or '关'}")
    for g in result["groups"]:
        print(f"  {g['name']:<4} {len(g['channels']):>3} 个")
    print(f"输出到 {out.resolve()}")


if __name__ == "__main__":
    main()
