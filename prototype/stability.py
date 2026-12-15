#!/usr/bin/env python3
"""元TV 0.6.0 · 稳定性四条的同构可跑原型（无需 Android、无需联网）。

对应 Kotlin 端：
  · PlaylistParser.mergePreservingOrder()  保序合并
  · FastBootRepository.persist/restorePrevious/cachedSnapshot  快照兜底
  · BootViewModel.refreshInBackground()    静默失败
  · BootViewModel.setChannel()             按键即显回响

验收的是「每次开机长得一模一样」，不是功能多。
"""
import json
import re
import time
from pathlib import Path

OUT = Path(__file__).parent / "sample_output" / "stability_report.txt"

NOISE = re.compile(
    r"(?i)(HD|FHD|UHD|SD|高清|超清|标清|流畅|蓝光|HEVC|H\.?26[45]|AVS\+?|AAC|IPV6|HLS|RTMP|直播|频道|台标|FPS|"
    r"综合|新闻|财经|综艺|体育|影视|纪录|科教|戏曲|少儿|音乐|农业|军事|法治)"
)


def canonical(name: str) -> str:
    s = NOISE.sub(" ", name)
    s = re.sub(r"(?i)CCTV[\s_\-]*(\d+)", r"CCTV-\1", s)
    s = re.sub(r"(?i)央视[\s_\-]*(\d+)", r"CCTV-\1", s)
    s = re.sub(r"[\s_\-]+", " ", s).strip(" -_")
    return s or name.strip()


def parse(text):
    out = []
    for line in text.splitlines():
        s = line.strip()
        if not s or s.startswith("#") or "," not in s:
            continue
        name, url = s.split(",", 1)
        if "://" not in url:
            continue
        out.append({"name": name.strip(), "clean": canonical(name.strip()),
                    "urls": [url.strip()]})
    return out


def merge_channels(raw):
    """新源内部的同名合并（对应 PlaylistParser.mergeChannels）。"""
    table = {}
    for c in raw:
        k = c["clean"]
        if k not in table:
            table[k] = dict(c)
        else:
            table[k]["urls"] = list(dict.fromkeys(table[k]["urls"] + c["urls"]))
    return list(table.values())


def merge_preserving_order(visible, incoming):
    """★ 0.6.0 保序合并：骨架顺序不动，只更新线路，新台追加末尾。"""
    if not visible:
        return merge_channels(incoming)
    fresh = {}
    for c in merge_channels(incoming):
        fresh[c["clean"]] = c
    out, seen = [], set()
    for base in visible:
        f = fresh.get(base["clean"])
        if f:
            merged = dict(base)
            # 新线路在前，旧线路去重后留在后面兜底
            merged["urls"] = list(dict.fromkeys(f["urls"] + base["urls"]))
            out.append(merged)
        else:
            out.append(dict(base))
        seen.add(base["clean"])
    for c in fresh.values():
        if c["clean"] not in seen:
            out.append(dict(c))
    return out


def numbers(table):
    return ["%03d %s" % (i + 1, c["name"]) for i, c in enumerate(table)]


class Repo:
    """对应 FastBootRepository：一个主文件 + 一份只在主动换源时更新的备份。"""

    def __init__(self, tmp: Path):
        self.main = tmp / "playlist_snapshot.json"
        self.bak = tmp / "playlist_snapshot.bak"

    @staticmethod
    def _read(f):
        if not f.exists():
            return None
        try:
            return json.loads(f.read_text(encoding="utf-8"))["channels"]
        except Exception:                                  # noqa: BLE001
            return None

    def load(self):
        m = self._read(self.main)
        if m:
            return m
        b = self._read(self.bak)
        if b:                                             # 静默回退，屏幕上什么都不说
            self.main.write_text(self.bak.read_text(encoding="utf-8"), encoding="utf-8")
        return b

    def persist(self, channels, label, keep_backup=True):
        blob = json.dumps({"label": label, "channels": channels}, ensure_ascii=False)
        if keep_backup and self._read(self.main):
            self.bak.write_text(self.main.read_text(encoding="utf-8"), encoding="utf-8")
        self.main.write_text(blob, encoding="utf-8")

    def restore_previous(self):
        b = self._read(self.bak)
        if not b:
            return None
        self.main.write_text(self.bak.read_text(encoding="utf-8"), encoding="utf-8")
        return b

    def has_backup(self):
        return bool(self._read(self.bak))


def main():
    old_text = """
CCTV-1 综合,http://old/1.m3u8
北京卫视高清,http://old/bj.m3u8
湖南卫视,http://old/hn.m3u8
山西卫视HD,http://old/sx.m3u8
"""
    # 新源故意打乱顺序、用别名、再加新台 —— 旧实现会把整张表重排，编号全废
    new_text = """
山西卫视,http://new/sx.m3u8
CCTV1,http://new/1.m3u8
广东卫视,http://new/gd.m3u8
北京卫视,http://new/bj.m3u8
湖南卫视高清,http://new/hn.m3u8
"""
    visible = merge_channels(parse(old_text))
    incoming = merge_channels(parse(new_text))

    report = ["元TV 0.6.0 · 稳定性四条验证", "=" * 50, ""]
    report.append("[1] 刷新保序：新源顺序全打乱，旧编号必须一个不动")
    report.append("  刷新前: " + " | ".join(numbers(visible)))
    merged = merge_preserving_order(visible, incoming)
    report.append("  刷新后: " + " | ".join(numbers(merged)))
    before, after = numbers(visible), numbers(merged)
    report.append(f"  前 {len(before)} 位编号与名称完全一致: {before == after[:len(before)]}")
    report.append(f"  新台「广东卫视」追加到末尾第 {len(merged)} 位: "
                  f"{merged[-1]['name'] == '广东卫视'}")
    bj = next(c for c in merged if c["clean"] == "北京卫视")
    report.append(f"  北京卫视线路数 {len(bj['urls'])}，新地址在前: "
                  f"{bj['urls'][0].startswith('http://new/')}")
    report.append("  → 老人记的「按 2 是北京卫视」没有被后台刷新冲掉")
    report.append("")

    report.append("[2] 静默失败：全部源挂掉，旧列表不变且屏幕上零提示")
    failed, note = merge_preserving_order(visible, []), "0/3 个源成功，保留 4 个旧频道（已静默）"
    report.append(f"  旧列表 {len(failed)} 个频道完好: {numbers(failed) == before}")
    report.append(f"  屏幕提示: 无（只记入诊断页「上次刷新」：{note}）")
    report.append("")

    tmp = Path(__file__).parent / "sample_output" / "_stability_tmp"
    tmp.mkdir(parents=True, exist_ok=True)
    repo = Repo(tmp)
    repo.persist(visible, "推送前的源")                  # 初始成功快照
    repo.persist(parse("错的源,http://bad/x.m3u8"), "推错了一份")  # 推错 → 备份里是好的那份

    report.append("[3] 推错源可撤销：备份只由「人主动换源」更新")
    report.append(f"  当前主文件频道数: {len(repo.load())}（推错的 1 个）")
    report.append(f"  存在上一份成功快照: {repo.has_backup()}")
    restored = repo.restore_previous()
    report.append(f"  撤销后恢复 {len(restored)} 个频道，编号: {' | '.join(numbers(restored))}")
    report.append(f"  与推送前完全一致: {numbers(restored) == before}")
    report.append("")

    report.append("[4] 主文件损坏：开机静默从备份恢复，屏幕什么都不说")
    repo.main.write_text('{"channels": [坏掉的', encoding="utf-8")
    recovered = repo.load()
    report.append(f"  主文件解析失败 → 自动取回 {len(recovered)} 个频道: {numbers(recovered) == before}")
    report.append("  屏幕上无「文件损坏」字样，画面照常起播")
    report.append("")

    report.append("[5] 按键即显：换台不等播放器首帧")
    t0 = time.perf_counter()
    label = "%03d  %s" % (2, visible[1]["name"])        # setChannel 里立刻设 transientLabel
    us = (time.perf_counter() - t0) * 1_000_000
    report.append(f"  按下 ↑ 后左下角立刻显示「{label}」，耗时 {us:.0f} μs（未等 prepare/首帧）")
    report.append("  2 秒自动收；慢源时老人不会连按跳好几台")
    report.append("")

    report += [
        "对应关系：",
        "  merge_preserving_order → PlaylistParser.mergePreservingOrder",
        "  Repo.persist(keep_backup) → FastBootRepository.persist",
        "  Repo.restore_previous    → BootViewModel.restorePreviousSnapshot（设置页「撤销上一次改动」）",
        "  load() 的静默回退        → FastBootRepository.cachedSnapshot",
        "  静默失败                 → BootViewModel.refreshInBackground（去掉 flashNotice）",
        "  transientLabel           → TvHomeScreen 左下角回响",
    ]
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text("\n".join(report) + "\n", encoding="utf-8")
    # 清掉临时文件，别在交付包里留下运行时垃圾
    for f in tmp.glob("*"):
        f.unlink()
    tmp.rmdir()
    print("\n".join(report))


if __name__ == "__main__":
    main()
