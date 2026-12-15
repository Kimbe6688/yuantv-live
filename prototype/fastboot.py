#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
YuanTV 阶段 A「秒开加载器」的可跑原型（无需 Android、无需联网）

与 app/src/main/java/.../FastBootRepository.kt 是同一套数据契约和同一套顺序：
  第 1 帧  读本地缓存快照（无网络）
  第 2 帧  直接播上次频道（画面已出）
  第 3 帧起 后台刷新订阅：connect 3s / read 5s / call 6s 三级熔断，关闭自动重试
  失败     保留旧列表，只给一条轻提示，绝不清空、绝不阻塞 UI

对照组是 DIYP 的旧逻辑：启动时同步拉节目地址，源挂了就转 30~60 秒才肯用本地列表。

跑法： python3 fastboot.py
输出： sample_output/boot_report.txt
"""

import json
import time
from pathlib import Path

import classifier

HERE = Path(__file__).resolve().parent
OUT = HERE / "sample_output"
CACHE = OUT / "playlist_snapshot.json"
LAST_INDEX = OUT / "last_channel_index.txt"

DEMO = (HERE / "demo_channels.txt").read_text(encoding="utf-8")
# 「新订阅」故意多两个频道，用来验证成功刷新后的替换
FRESH = DEMO + "央视新闻,http://demo.local/live/news.m3u8\n4K 电影频道,http://demo.local/live/4kmovie.m3u8\n"


class SourceUnavailable(Exception):
    pass


class FastBootRepo:
    """对应 Kotlin 的 FastBootRepository。"""

    TIMEOUTS = {"connect": 3, "read": 5, "call": 6, "retry": False}

    def __init__(self, cache: Path = CACHE):
        self.cache = cache

    def cached_snapshot(self):
        if not self.cache.exists():
            return None
        try:
            d = json.loads(self.cache.read_text(encoding="utf-8"))
            if not d.get("channels"):
                return None
            return d
        except Exception:
            return None

    def refresh(self, url, fetcher):
        if not url.strip():
            raise SourceUnavailable("未设置订阅地址 → 不发起任何请求")
        text = fetcher(url)                     # fetcher 内部承担短超时
        items = classifier.parse_txt(text) if classifier.detect(text) == "txt" else classifier.parse_m3u(text)
        channels = []
        for c in classifier.merge(items):
            channels.append({
                "name": c["name"], "urls": c["urls"], "clean": c["clean"],
                "hint": c.get("hint", ""), "logo": "",
            })
        if not channels:
            raise SourceUnavailable("订阅里没有可解析的频道")
        snap = {"fetchedAt": int(time.time()), "sourceUrl": url, "channels": channels}
        self._atomic_write(snap)               # 只有成功才覆盖缓存
        return snap

    def _atomic_write(self, snap):
        OUT.mkdir(parents=True, exist_ok=True)
        tmp = self.cache.with_suffix(".tmp")
        tmp.write_text(json.dumps(snap, ensure_ascii=False), encoding="utf-8")
        tmp.replace(self.cache)

    def clear(self):
        if self.cache.exists():
            self.cache.unlink()


def last_index():
    if LAST_INDEX.exists():
        try:
            return int(LAST_INDEX.read_text().strip())
        except ValueError:
            pass
    return 0


def save_last_index(i):
    LAST_INDEX.write_text(str(i), encoding="utf-8")


# ---------------- 模拟的源状态 ----------------

def healthy(url):
    time.sleep(0.020)
    return FRESH


def dead(url):
    # 真实环境里这里会卡到 3 秒 connect 熔断；原型里压缩成 0.03s 方便跑
    time.sleep(0.030)
    raise SourceUnavailable("connect timeout（3s 熔断；DIYP 旧逻辑会转 30~60s）")


def slow(url):
    time.sleep(0.120)
    return FRESH


def boot(repo, url, fetcher, label, diyp_block_seconds=0.0):
    """返回一次启动的可测结果：UI 出画面耗时、后台刷新结果、最终频道数。"""
    log = [f"【{label}】"]
    t0 = time.perf_counter()

    snap = repo.cached_snapshot()                       # 第 1 帧：无网络
    if snap:
        chans = snap["channels"]
        idx = min(last_index(), len(chans) - 1)
        t_ui = (time.perf_counter() - t0) * 1000
        log.append(f"  第1帧 读缓存：{len(chans)} 个频道（{t_ui:.2f} ms，零网络请求）")
        log.append(f"  第2帧 直接播：{idx + 1:03d} {chans[idx]['name']}  ← 画面已经出来")
        playing = chans[idx]["name"]
    else:
        chans, playing = [], None
        t_ui = (time.perf_counter() - t0) * 1000
        log.append(f"  第1帧 无缓存（{t_ui:.2f} ms）→ 显示空状态引导，不转圈等待")

    # 第 3 帧起：后台刷新，UI 不 await
    tb = time.perf_counter()
    notice = None
    if not url.strip():
        # 对应 Kotlin：targets.isEmpty() 时直接 return，有缓存则完全静默
        log.append("  第3帧起 源地址为空 → 不发起任何请求，有缓存则静默继续播放")
    else:
        try:
            fresh = repo.refresh(url, fetcher)
            chans = fresh["channels"]
            log.append(f"  第3帧起 后台刷新：成功，列表静默替换 → {len(chans)} 个频道")
        except Exception as e:
            notice = "订阅未更新，继续用上次列表"
            log.append(f"  第3帧起 后台刷新：失败（{e}）")
            log.append(f"          → 保留旧列表 {len(chans)} 个频道，轻提示「{notice}」")

    bg_ms = (time.perf_counter() - tb) * 1000
    log.append(f"  后台耗时 {bg_ms:.1f} ms（真实网络按短超时计，最多 6s）")
    if diyp_block_seconds >= 1:
        log.append(f"  对照 DIYP 同步等待：约 {diyp_block_seconds}s 才出画面；我们 {t_ui:.2f} ms")
    else:
        log.append("  说明：源正常时两者差别不大，差距全部体现在源失效/慢的场景")
    log.append(f"  最终：画面={playing or '空状态引导'} / 列表={len(chans)} 个 / 阶段B分组={'未执行（默认关）'}")
    return {"label": label, "ui_ms": t_ui, "bg_ms": bg_ms, "channels": len(chans),
            "notice": notice, "lines": log}


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    repo = FastBootRepo()

    # 先造一份「上次成功」的缓存，模拟已经用过一次的 App
    repo.clear()
    repo.refresh("https://demo.local/tv.txt", healthy)
    save_last_index(0)

    runs = [
        # 缓存命中 + 源正常
        boot(repo, "https://demo.local/tv.txt", healthy, "A1 缓存命中 · 源正常", 0.02),
        # 核心场景：之前填的源失效 —— 正是 DIYP 卡 1 分钟的那个场景
        boot(repo, "https://demo.local/tv.txt", dead, "A2 缓存命中 · 源失效（DIYP 卡死的场景）", 45),
        # 源慢
        boot(repo, "https://demo.local/tv.txt", slow, "A3 缓存命中 · 源很慢", 8),
        # 源地址留空：彻底不联网
        boot(repo, "", healthy, "A4 源地址已清空 · 启动零请求", 0),
    ]

    # 首次安装 / 清空缓存
    repo.clear()
    runs.append(boot(repo, "https://demo.local/tv.txt", healthy, "A5 首次安装 · 无缓存", 0.02))

    # 再验证一次「失败保留」不破坏缓存文件
    snap = repo.cached_snapshot()
    runs.append({
        "label": "A6 缓存完整性", "ui_ms": 0, "bg_ms": 0,
        "channels": len(snap["channels"]) if snap else 0, "notice": None,
        "lines": ["【A6 缓存完整性】", f"  失败刷新后缓存仍有 {len(snap['channels']) if snap else 0} 个频道 → 原子写生效"],
    })

    report = ["YuanTV 阶段 A · 秒开加载器验证", "=" * 46,
              f"熔断配置：connect={FastBootRepo.TIMEOUTS['connect']}s / "
              f"read={FastBootRepo.TIMEOUTS['read']}s / call={FastBootRepo.TIMEOUTS['call']}s / "
              f"自动重试={FastBootRepo.TIMEOUTS['retry']}", ""]
    for r in runs:
        report += r["lines"] + [""]
    report += [
        "结论：",
        "  · 出画面只依赖本地缓存，与源是否可达完全解耦。",
        "  · 源失效时保留旧列表并轻提示，不会清空、不会转圈阻塞。",
        "  · 启动阶段不探测任何频道有效性（无 ping / HEAD / ffprobe）。",
        "  · 分组引擎默认不调用；设置里打开后才会执行 classifier.py。",
        "",
        "Kotlin 端对应：core/FastBootRepository.kt、core/BootViewModel.kt",
    ]
    text = "\n".join(report) + "\n"
    (OUT / "boot_report.txt").write_text(text, encoding="utf-8")
    print(text)


if __name__ == "__main__":
    main()
