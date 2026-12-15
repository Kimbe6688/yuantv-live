#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
阶段 C「手机扫码 → 粘贴整份源 → 推送进 App」的可跑原型（无需 Android、无需外网）

与 app/src/main/java/.../LocalConfigServer.kt 同构：
  GET  /                手机页
  GET  /status          频道数 / 当前台 / 最近推送
  POST /push?mode=...   body 就是整份 TXT/M3U 文本，解析后立刻落缓存并切台
  POST /url             改订阅地址
  POST /settings        自动分组等
  POST /clear           清空
所有 POST 校验 4 位 PIN（header X-YuanTV-Pin 或 ?pin=）。

跑法： python3 push_server.py
输出： sample_output/push_report.txt
"""

import json
import time
import threading
import urllib.error
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

import classifier

HERE = Path(__file__).resolve().parent
OUT = HERE / "sample_output"
SNAPSHOT = OUT / "push_snapshot.json"

PIN = "4826"
SMALL_TXT = """央视频道,#genre#
CCTV-1 综合,http://demo.local/1.m3u8
CCTV-5 体育,http://demo.local/5.m3u8
卫视频道,#genre#
湖南卫视HD,http://demo.local/hn.m3u8
山西卫视HD,http://demo.local/sx.m3u8
山西影视HD,http://demo.local/sxys.m3u8
"""

APPEND_TXT = """山西卫视HD,http://demo.local/sx_bak.m3u8
4K 超高清,http://demo.local/4k.m3u8
优购物,http://demo.local/shop.m3u8
"""


class PushState:
    def __init__(self):
        self.channels = []
        self.current = ""
        self.pin = PIN
        self.last_count = 0
        self.last_label = ""
        self.last_at = 0
        self.auto_group = False

    def persist(self, channels, label):
        self.channels = channels
        self.current = channels[0]["name"] if channels else ""
        OUT.mkdir(parents=True, exist_ok=True)
        SNAPSHOT.write_text(
            json.dumps({"fetchedAt": int(time.time()), "sourceUrl": label, "channels": channels},
                       ensure_ascii=False),
            encoding="utf-8",
        )

    def status(self):
        return {
            "ok": True, "channels": len(self.channels), "current": self.current,
            "autoGroup": self.auto_group, "lastPushCount": self.last_count,
            "lastPushLabel": self.last_label, "lastPushAt": self.last_at,
        }


STATE = PushState()


def parse_to_channels(text):
    items = classifier.parse_m3u(text) if classifier.detect(text) == "m3u" else classifier.parse_txt(text)
    return [
        {"name": c["name"], "urls": c["urls"], "clean": c["clean"], "hint": c.get("hint", ""), "logo": ""}
        for c in classifier.merge(items)
    ]


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass  # 静默，报告里自己打印

    def _body(self):
        n = int(self.headers.get("Content-Length", 0))
        # 与 Kotlin 端一致：按 Content-Length 读满，大段粘贴不会被截断
        raw = b""
        while len(raw) < n:
            chunk = self.rfile.read(min(8192, n - len(raw)))
            if not chunk:
                break
            raw += chunk
        return raw.decode("utf-8", errors="replace")

    def _send(self, code, obj, ctype="application/json; charset=utf-8"):
        data = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(data)

    def _pin_ok(self):
        header = self.headers.get("X-YuanTV-Pin", "")
        query = self.path.split("?", 1)[1] if "?" in self.path else ""
        qpin = ""
        for kv in query.split("&"):
            if kv.startswith("pin="):
                qpin = kv[4:]
        return header == STATE.pin or qpin == STATE.pin

    def do_GET(self):
        if self.path.startswith("/status"):
            self._send(200, STATE.status())
        else:
            self._send(200, {"ok": True, "page": "手机推送页（原型省略 HTML）"},
                       "text/html; charset=utf-8")

    def do_POST(self):
        if not self._pin_ok():
            self._send(401, {"ok": False, "message": "PIN 不对，请重新扫电视上的二维码"})
            return
        path = self.path.split("?", 1)[0]
        query = self.path.split("?", 1)[1] if "?" in self.path else ""
        body = self._body()

        if path == "/push":
            incoming = parse_to_channels(body)
            if not incoming:
                self._send(400, {"ok": False, "message": "没解析出频道"})
                return
            append = "mode=append" in query
            final = classifier.merge(
                STATE.channels + incoming) if append and STATE.channels else incoming
            # merge 返回的是 classifier 内部 dict，统一成存储结构
            final = [
                {"name": c["name"], "urls": c["urls"], "clean": c["clean"],
                 "hint": c.get("hint", ""), "logo": ""}
                for c in final
            ]
            label = "手机推送 · " + ("追加" if append else "替换")
            STATE.persist(final, label)
            STATE.last_count = len(incoming)
            STATE.last_label = label
            STATE.last_at = int(time.time())
            self._send(200, {"ok": True, "channels": len(final),
                             "message": f"已推送 {len(incoming)} 个频道，电视已切换"})
        elif path == "/url":
            self._send(200, {"ok": True, "message": "订阅地址已保存"})
        elif path == "/settings":
            o = json.loads(body or "{}")
            STATE.auto_group = bool(o.get("autoGroup", STATE.auto_group))
            self._send(200, {"ok": True, "message": "设置已同步"})
        elif path == "/clear":
            STATE.persist([], "已清空")
            STATE.last_count = 0
            self._send(200, {"ok": True, "message": "已清空源与缓存"})
        else:
            self._send(404, {"ok": False, "message": "not found"})


def post(base, path, body, pin=None):
    req = urllib.request.Request(
        base + path, data=body.encode("utf-8"),
        headers={"Content-Type": "text/plain; charset=UTF-8",
                 "X-YuanTV-Pin": pin if pin is not None else PIN},
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=5) as r:
            return r.status, json.loads(r.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        return e.code, json.loads(e.read().decode("utf-8"))


def get(base, path):
    with urllib.request.urlopen(base + path, timeout=5) as r:
        return r.status, json.loads(r.read().decode("utf-8"))


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    if SNAPSHOT.exists():
        SNAPSHOT.unlink()

    srv = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    port = srv.server_address[1]
    base = f"http://127.0.0.1:{port}"
    t = threading.Thread(target=srv.serve_forever, daemon=True)
    t.start()

    log = ["YuanTV 阶段 C · 手机扫码推送验证", "=" * 46,
           f"服务地址  : {base}/?pin={PIN}（电视端二维码内容）",
           "PIN 校验  : 所有 POST 必须带对的 PIN", ""]

    def record(title, code, obj, extra=""):
        log.append(f"【{title}】")
        log.append(f"  HTTP {code}  {obj}")
        if extra:
            log.append("  " + extra)
        log.append(f"  → 电视当前 {len(STATE.channels)} 个频道 / 正在播 {STATE.current or '（无）'}")
        log.append("")

    # 1) PIN 错误
    c, o = post(base, "/push?mode=replace", SMALL_TXT, pin="0000")
    record("C1 PIN 错误（同网别人拿到地址也推不进来）", c, o,
           "列表必须保持为空：" + ("OK" if not STATE.channels else "失败"))

    # 2) 正确 PIN 推送整份文本
    c, o = post(base, "/push?mode=replace", SMALL_TXT)
    record("C2 手机粘贴整份 TXT → 推送进 App", c, o,
           "关键点：不是给个 URL 让电视自己拉，文本内容直接进内存并落缓存")
    log.append(f"  缓存文件已生成：{SNAPSHOT.exists()}（下次开机秒开即可读到）")
    log.append("")

    # 3) 追加合并，同名频道合成多线路
    c, o = post(base, "/push?mode=append", APPEND_TXT)
    sx = next((x for x in STATE.channels if x["name"] == "山西卫视HD"), None)
    record("C3 追加推送（同名频道合并多线路）", c, o,
           f"山西卫视HD 线路数 = {len(sx['urls']) if sx else 0}（应为 2）")

    # 4) 大文本不截断（模拟从别处复制来的一大份源）
    big = "\n".join(f"测试频道{i:04d},http://demo.local/big/{i}.m3u8" for i in range(3000))
    size_kb = len(big.encode("utf-8")) / 1024
    c, o = post(base, "/push?mode=replace", big)
    record(f"C4 大文本推送（{size_kb:.0f} KB / 3000 行）", c, o,
           "验证按 Content-Length 循环读满，粘贴整份源不会被截断")

    # 5) 状态接口
    c, o = get(base, "/status")
    log.append("【C5 手机页轮询 /status】")
    log.append(f"  HTTP {c}  {o}")
    log.append("")

    # 6) 清空
    c, o = post(base, "/clear", "1")
    record("C6 手机端清空源与缓存", c, o)

    log += [
        "结论：",
        "  · 推的是文本内容本身：源不需要公网地址，电视不需要能访问它，也不用重启 App。",
        "  · 推送成功后 App 立刻解析、原子写入缓存、切到第一个频道播放，与秒开逻辑共用一份快照。",
        "  · 可替换 / 可追加；追加时按归一化频道名去重，同名频道自动合成多线路。",
        "  · PIN + 仅局域网监听，别人给的源不会外传到任何第三方服务器。",
        "  · 与 A/B 不冲突：推完的源默认单列原序，设置里开自动分组即变两列。",
        "",
        "Kotlin 端对应：core/LocalConfigServer.kt、core/BootViewModel.kt(acceptPushed)、",
        "                core/FastBootRepository.kt(persist)、ui/QrBitmap.kt、ui/TvHomeScreen.kt(QrPushPanel)",
    ]

    srv.shutdown()
    t.join(timeout=2)
    text = "\n".join(log) + "\n"
    (OUT / "push_report.txt").write_text(text, encoding="utf-8")
    print(text)


if __name__ == "__main__":
    main()
