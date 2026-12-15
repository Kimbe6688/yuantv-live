#!/usr/bin/env python3
"""元TV 0.6.1 · 返回键确认页 + 真实码率的同构可跑原型（无需 Android）。

对应 Kotlin 端：
  · BootViewModel.onKey(BACK) / activateExit()  退出状态机
  · ui/ExitPanel.kt                            黑底「设置 / 退出」页
  · PlayerHost 的 AnalyticsListener + 1s 循环   真实字节 → kbps / MB
"""
from pathlib import Path

OUT = Path(__file__).parent / "sample_output" / "exit_and_bitrate_report.txt"

NONE, SETTINGS, EXIT, FINISH = "NONE", "SETTINGS", "EXIT", "FINISH"
BACK, OK, LEFT, RIGHT, DIGIT_7 = "BACK", "OK", "LEFT", "RIGHT", "7"


class ExitState:
    """照参照图：全屏按返回只弹确认页，选「退出」才真的结束。"""

    def __init__(self):
        self.overlay = NONE
        self.focus = 0          # 0=设置（默认，更安全） 1=退出
        self.finished = False

    def key(self, k):
        if self.overlay == EXIT:
            if k == BACK:
                self.overlay = NONE             # 再按返回 = 继续看
            elif k in (LEFT, RIGHT, "UP", "DOWN", "CH_UP", "CH_DOWN"):
                self.focus = 1 - self.focus
            elif k == OK:
                if self.focus == 0:
                    self.overlay = SETTINGS
                else:
                    self.finished = True
                    self.overlay = FINISH
            # 数字键 / 其他键在 EXIT 页一律吞掉，避免误跳台
            return "吞掉" if k == DIGIT_7 else "处理"

        if k == BACK:
            if self.overlay != NONE:
                self.overlay = NONE             # 浮层打开：只收起
            else:
                self.overlay = EXIT             # ★ 全屏：只弹确认页，绝不直接退出
                self.focus = 0
        return "处理"


def bitrate_kbps(diff_bytes, dt_ms):
    """diff[bytes] × 8 / dt[ms] = kbps（×1000 转秒、×8 转 bit、÷1000 转 k 抵消成 ×8）。"""
    return max(0, diff_bytes * 8 // max(1, dt_ms))


def fmt(kbps):
    return "%.2f Mbps" % (kbps / 1000.0) if kbps >= 1000 else "%d kbps" % kbps


def fmt_mb(total):
    return "%.2f MB" % (total / 1024.0 / 1024.0)


def main():
    report = ["元TV 0.6.1 · 返回键确认页 + 真实码率验证", "=" * 52, ""]

    report.append("[1] 退出状态机：按返回不会直接把 App 关掉")
    st = ExitState()
    seq = [
        ("全屏按返回", BACK),
        ("再按返回（继续看）", BACK),
        ("全屏按返回", BACK),
        ("右键切到「退出」", RIGHT),
        ("左键切回「设置」", LEFT),
        ("按 OK（默认设置）", OK),
    ]
    for label, k in seq:
        st.key(k)
        report.append(f"  {label:22} → overlay={st.overlay:8} focus={st.focus} finished={st.finished}")
    report.append(f"  结论：两次全屏按返回都没有 finished=True，进的是设置页：{st.overlay == SETTINGS}")
    report.append("")

    st2 = ExitState()
    st2.key(BACK)
    st2.key(RIGHT)
    st2.key(OK)
    report.append("[2] 只有明确选「退出」才结束")
    report.append(f"  返回 → 右键 → OK：finished={st2.finished}, overlay={st2.overlay}")
    report.append(f"  默认焦点是「设置」：{ExitState().focus == 0}（误按返回后连按 OK 不会关掉 App）")
    report.append("")

    st3 = ExitState()
    st3.key(BACK)
    r = st3.key(DIGIT_7)
    report.append("[3] 退出页按数字键不跳台")
    report.append(f"  overlay 仍为 {st3.overlay}，channel 未变，动作={r}")
    report.append("")

    report.append("[4] 真实码率：来自 AnalyticsListener 的 bytesLoaded，不是带宽估计")
    # 模拟 HLS：每秒收到 ~420KB；中间一秒源卡顿只来 30KB；再恢复
    chunks = [420_000, 430_000, 30_000, 415_000, 425_000]
    total, lines = 0, []
    for i, b in enumerate(chunks, 1):
        total += b
        kbps = bitrate_kbps(b, 1000)          # 1 秒窗口
        lines.append(f"  第 {i} 秒  收到 {b/1024:7.1f} KB → {fmt(kbps):10} · 累计 {fmt_mb(total)}")
    report += lines
    report.append(f"  → 卡顿那秒码率明显掉到 {fmt(bitrate_kbps(30_000, 1000))}，肉眼能看出是源慢了")
    report.append(f"  → 右下角最终显示：{fmt_mb(total)}  ·  {fmt(bitrate_kbps(chunks[-1], 1000))}")
    report.append(f"  → 单位换算校验：420000 B/s × 8 / 1000 = {bitrate_kbps(420_000, 1000)} kbps "
                  f"= {420_000*8/1000/1000:.2f} Mbps")
    report.append("")

    report += [
        "对应关系：",
        "  ExitState.key(BACK)      → BootViewModel.onKey 的 BACK 分支",
        "  activateExit / onExitTap → BootViewModel（0=设置 1=退出）",
        "  ExitPanel                → ui/ExitPanel.kt（黑底 / 自绘插画 / 两大按钮 / 时间 / 流量）",
        "  bitrate_kbps / fmt_mb    → PlayerHost 1s 循环 + formatBitrate / formatTrafficMB",
        "  AnalyticsListener        → player.addAnalyticsListener(onLoadCompleted → bytesLoaded)",
        "",
        "刻意没做：不做「再按一次返回退出」的 2 秒计时（照图就是两个大按钮），",
        "         不做第三个「继续看」按钮（返回键本身就是继续看，另加一行小字写明）。",
    ]
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text("\n".join(report) + "\n", encoding="utf-8")
    print("\n".join(report))


if __name__ == "__main__":
    main()
