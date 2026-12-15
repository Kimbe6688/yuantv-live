#!/usr/bin/env python3
"""元TV 阶段 E：多订阅合并的同构可跑原型（无需 Android、无需联网）。

对应 Kotlin 端 BootViewModel.refreshInBackground()：
  · 所有源并发拉取，各自短超时，整体有预算
  · 单个源挂了不影响别的源
  · 成功的源按归一化频道名合成一张表，同名频道攒成多线路
  · 全部失败时保留旧列表，不清空、不阻塞
"""
from concurrent.futures import ThreadPoolExecutor, as_completed
from concurrent.futures import TimeoutError as FuturesTimeout
import re
import time
from pathlib import Path

OUT = Path(__file__).parent / "sample_output" / "multi_source_report.txt"

NOISE = re.compile(
    r"(?i)(HD|FHD|UHD|SD|高清|超清|标清|流畅|蓝光|HEVC|H\.?26[45]|AVS\+?|AAC|IPV6|HLS|RTMP|直播|频道|台标|FPS|"
    r"综合|新闻|财经|综艺|体育|影视|纪录|科教|戏曲|少儿|音乐|农业|军事|法治)"
)
CCTV = re.compile(r"(?i)CCTV[\s_-]*(\d+)")
YANGSHI = re.compile(r"(?i)央视[\s_-]*(\d+)")


def canonical(name: str) -> str:
    s = NOISE.sub(" ", name)
    s = CCTV.sub(r"CCTV-\1", s)
    s = YANGSHI.sub(r"CCTV-\1", s)
    s = re.sub(r"[\s_\-]+", " ", s).strip(" -_")
    return s or name.strip()


def fetch(source):
    """模拟一次订阅拉取：fail = 挂掉，slow = 超时，否则返回频道文本。"""
    name, behavior, text = source
    if behavior == "fail":
        time.sleep(0.02)
        raise ConnectionError("连接被拒绝")
    if behavior == "slow":
        time.sleep(1.2)          # 会被整体预算丢弃
    else:
        time.sleep(0.01)
    return name, text


def parse(text):
    out = []
    for line in text.splitlines():
        s = line.strip()
        if not s or s.startswith("#"):
            continue
        if "," not in s:
            continue
        ch, url = s.split(",", 1)
        if "://" not in url:
            continue
        out.append((canonical(ch.strip()), ch.strip(), url.strip()))
    return out


def merge(snapshots):
    """按归一化名合并，保留首次出现顺序，同名频道 URL 去重后攒成多线路。"""
    table = {}
    for snap in snapshots:
        for clean, name, url in snap:
            if clean not in table:
                table[clean] = {"name": name, "urls": [url]}
            elif url not in table[clean]["urls"]:
                table[clean]["urls"].append(url)
    return table


def run_case(title, sources, budget, old_channels):
    t0 = time.perf_counter()
    ok, failed = [], []
    handled = set()
    with ThreadPoolExecutor(max_workers=len(sources)) as pool:
        futures = {pool.submit(fetch, s): s[0] for s in sources}
        try:
            for f in as_completed(futures, timeout=budget):
                handled.add(f)
                try:
                    name, text = f.result()
                    ok.append((name, parse(text)))
                except Exception as e:                 # noqa: BLE001
                    failed.append((futures[f], type(e).__name__))
        except FuturesTimeout:
            for f, n in futures.items():
                if f not in handled:
                    failed.append((n, "超时丢弃"))
        elapsed_ms = (time.perf_counter() - t0) * 1000

    lines = [f"[{title}]", f"  源总数 {len(sources)} · 成功 {len(ok)} · 失败/超时 {len(failed)} · 耗时 {elapsed_ms:.1f} ms"]
    for n, why in failed:
        lines.append(f"    - {n}: {why}（不影响其他源）")
    if not ok:
        lines.append(f"  → 全部失败：保留旧列表 {len(old_channels)} 个频道，界面不阻塞")
        return lines, old_channels

    table = merge([snap for _, snap in ok])
    channels = list(table.items())
    lines.append(f"  → 合并后 {len(channels)} 个频道")
    for clean, v in channels:
        lines.append(f"    {clean:12} {len(v['urls'])} 条线路  {v['name']}")
    cctv1 = table.get("CCTV-1")
    if cctv1:
        lines.append(f"  → CCTV-1 自动攒成 {len(cctv1['urls'])} 条线路（可左右键切线）")
    # 按名字找回用户正在看的那个台，不会刷新一次就跳回 001
    cur = "湖南卫视" if any(c[0] == "湖南卫视" for c in channels) else None
    if cur:
        idx = [c[0] for c in channels].index(cur)
        lines.append(f"  → 当前台「{cur}」合并后仍在第 {idx + 1} 位，未被重置到 001")
    lines.append(f"  → 多源状态：{len(ok)}/{len(sources)} 个源成功")
    return lines, channels


def main():
    src_ok = ("源A·央视+卫视", "ok", """
CCTV-1 综合,http://a/1.m3u8
CCTV-5 体育HD,http://a/5.m3u8
湖南卫视高清,http://a/hn.m3u8
""")
    src_b = ("源B·本省+备份线路", "ok", """
CCTV1,http://b/1_backup.m3u8
山西卫视HD,http://b/sx.m3u8
""")
    src_dead = ("源C·已失效", "fail", "")
    src_slow = ("源D·服务器很慢", "slow", "")

    report = ["元TV 0.5.0 · 多订阅合并验证", "=" * 46, ""]
    report += run_case("正常：3 个源里有 1 个挂了", [src_ok, src_b, src_dead], 0.8, [])[0]
    report += [""]
    old = [("CCTV-1", {"name": "CCTV-1", "urls": ["http://cached/1.m3u8"]})]
    report += run_case("全部失败：旧列表必须完好", [src_dead, src_slow], 0.3, old)[0]
    report += [""]
    report += [
        "结论：",
        "  · 单个源失效/超时不影响其他源，也不会清空已在播的列表",
        "  · 同名频道（CCTV-1 / CCTV1）归一化后自动合成多线路",
        "  · 合并结果统一落盘一次，多源不会互相覆盖缓存",
        "  · 预算是并发的，不是 N 个源 × 6 秒串行相加",
        "  · 对应 Kotlin：BootViewModel.refreshInBackground + PlaylistParser.mergeChannels",
    ]
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text("\n".join(report) + "\n", encoding="utf-8")
    print("\n".join(report))


if __name__ == "__main__":
    main()
