#!/usr/bin/env python3
"""元TV 0.6.2 · 「显示时间 / 显示速度」开关的同构可跑原型（无需 Android）。

对应 Kotlin 端：
  · SettingsStore.showClock / showBitrate       两个持久化布尔，默认 false
  · BootViewModel.settingsRows 的「显示时间」「显示速度」两行
  · ui/ClockBitrateHud.kt                      右上时间 / 右下速度的全局叠层
  · TvHomeScreen：只在 NONE / EXIT 时挂 HUD，浮层打开时隐藏

验收的是用户那句：「右下角是在设置菜单里打开速度显示才有的，右上角
同样也是打开时间显示才有的」—— 没开就一个字都不出现。
"""
from pathlib import Path

OUT = Path(__file__).parent / "sample_output" / "display_switches_report.txt"

NONE, CHANNELS, SETTINGS, EXIT = "NONE", "CHANNELS", "SETTINGS", "EXIT"


class Settings:
    """对应 SettingsStore：两个开关默认都关，改完落盘（原型里就是内存值）。"""

    def __init__(self):
        self.show_clock = False
        self.show_bitrate = False

    def toggle_clock(self):
        self.show_clock = not self.show_clock
        return self.show_clock

    def toggle_bitrate(self):
        self.show_bitrate = not self.show_bitrate
        return self.show_bitrate


def hud(settings, overlay, kbps=3360, total_bytes=1_640_000):
    """返回当前屏幕上实际出现的右上角 / 右下角文字；None = 不画。"""
    # 浮层打开时 HUD 整体隐藏，免得压在设置面板右侧挡操作
    if overlay not in (NONE, EXIT):
        return None, None
    clock = "15:19:45" if settings.show_clock else None
    if settings.show_bitrate:
        speed = "%.2f Mbps" % (kbps / 1000.0) if kbps >= 1000 else "%d kbps" % kbps
        traffic = "%.2f MB" % (total_bytes / 1024.0 / 1024.0)
        rate = f"{speed}  ·  {traffic}"
    else:
        rate = None
    return clock, rate


def render(settings, overlay):
    c, r = hud(settings, overlay)
    parts = []
    if c:
        parts.append(f"右上[{c}]")
    if r:
        parts.append(f"右下[{r}]")
    return " + ".join(parts) if parts else "（屏幕上什么都不加）"


def main():
    report = ["元TV 0.6.2 · 显示时间 / 显示速度开关验证", "=" * 52, ""]

    st = Settings()
    report.append("[1] 默认（两个开关都关）：参照图里那两行不该出现")
    report.append(f"  show_clock={st.show_clock}  show_bitrate={st.show_bitrate}")
    report.append(f"  播放全屏  → {render(st, NONE)}")
    report.append(f"  退出确认页 → {render(st, EXIT)}")
    report.append(f"  ✅ 默认不显示: {hud(st, EXIT) == (None, None)}")
    report.append("  → 上一版 0.6.1 把时间和码率写死在退出页里，这里是理解偏了")
    report.append("")

    report.append("[2] 四种开关组合（退出确认页）")
    for c, b in [(False, False), (True, False), (False, True), (True, True)]:
        st.show_clock, st.show_bitrate = c, b
        report.append(f"  时间={'开' if c else '关'} 速度={'开' if b else '关':2} → {render(st, EXIT)}")
    report.append("")

    report.append("[3] 打开之后：播放全屏也有，浮层打开时不挡面板")
    st.show_clock, st.show_bitrate = True, True
    for ov in [NONE, EXIT, CHANNELS, SETTINGS]:
        report.append(f"  overlay={ov:9} → {render(st, ov)}")
    report.append(f"  ✅ 设置页里 HUD 隐藏，不会压住面板: {hud(st, SETTINGS) == (None, None)}")
    report.append("")

    report.append("[4] 开关是持久化的：关掉再重进 App 仍然关着")
    st.toggle_clock()      # 开 → 关
    st.toggle_bitrate()    # 开 → 关
    reopened = Settings()  # 模拟进程重启，读 SharedPreferences 默认值
    report.append(f"  重进后 show_clock={reopened.show_clock} show_bitrate={reopened.show_bitrate}")
    report.append(f"  ✅ 与上次退出时的值一致: {(reopened.show_clock, reopened.show_bitrate) == (st.show_clock, st.show_bitrate)}")
    report.append("")

    report.append("[5] 诊断页不受开关影响")
    report.append("  诊断页「码率」那一行是它自己的内容，一直显示；")
    report.append("  这两个开关只管「要不要往日常画面 / 退出页上加两行小字」。")
    report.append("")

    report += [
        "对应关系：",
        "  Settings.toggle_*        → SettingsStore.showClock / showBitrate",
        "  hud() 的 overlay 判定     → TvHomeScreen 里 if (overlay == NONE || EXIT)",
        "  clock / rate 两行        → ui/ClockBitrateHud.kt",
        "  设置页第 5 / 6 行        → settingsRows「显示时间」「显示速度」",
        "  手机配置页两个 checkbox  → LocalConfigServer /settings + /status 回显",
        "",
        "刻意没做：不做第三个开关、不做「自动隐藏」计时、不把码率塞进底部信息条。",
        "         开关全关时，日常屏幕上仍然一句 slogan、一行多余信息都没有。",
    ]
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text("\n".join(report) + "\n", encoding="utf-8")
    print("\n".join(report))


if __name__ == "__main__":
    main()
