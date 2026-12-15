#!/usr/bin/env python3
"""用 GitHub Contents API 上传元TV 源码到仓库（绕过本地 git push 的代理问题）。
token 从环境变量 GITHUB_TOKEN 读取，不写死在文件里。"""
import os, base64, json, urllib.request, urllib.error, sys

TOKEN = os.environ.get("GITHUB_TOKEN", "").strip()
OWNER, REPO, BRANCH = "Kimbe6688", "yuantv-live", "main"
ROOT = os.path.dirname(os.path.abspath(__file__))
MSG = "YuanTV: DIYP 8-item settings + m3u/txt encoding fix + REA-based replica"

# 编译必需文件（相对 ROOT）。目录文件不上传。
FILES = [
    ".github/workflows/build-apk.yml",
    "settings.gradle.kts", "build.gradle.kts", "gradle.properties",
    "gradle/wrapper/gradle-wrapper.properties",
    "app/build.gradle.kts", "app/yuantv-debug.keystore",
    "app/src/main/AndroidManifest.xml",
    "app/src/main/assets/rules.json",
    "app/src/main/res/drawable/ic_banner.xml",
    "app/src/main/res/drawable/ic_launcher.xml",
    "app/src/main/res/values/strings.xml",
    "app/src/main/res/values/themes.xml",
    "app/src/main/res/xml/network_security_config.xml",
    "README.md",
]
# 递归加入所有 kt 源码
for dp, _, fns in os.walk(os.path.join(ROOT, "app/src/main/java")):
    for fn in fns:
        if fn.endswith(".kt"):
            FILES.append(os.path.relpath(os.path.join(dp, fn), ROOT).replace("\\", "/"))

def api(path, method="GET", data=None):
    url = f"https://api.github.com/repos/{OWNER}/{REPO}/contents/{path}"
    params = {"message": MSG, "branch": BRANCH}
    if data is not None:
        params["content"] = base64.b64encode(data).decode("ascii")
        # 若已存在需带 sha
        try:
            req = urllib.request.Request(url + f"?ref={BRANCH}", headers={"Authorization": f"Bearer {TOKEN}", "User-Agent": "yuantv-upload"})
            existing = json.load(urllib.request.urlopen(req, timeout=30))
            if isinstance(existing, dict) and "sha" in existing:
                params["sha"] = existing["sha"]
        except urllib.error.HTTPError as e:
            if e.code != 404:
                pass
    body = json.dumps(params).encode("utf-8")
    req = urllib.request.Request(url, data=body, method=method,
        headers={"Authorization": f"Bearer {TOKEN}", "Accept": "application/vnd.github+json", "User-Agent": "yuantv-upload", "Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            return r.status, json.load(r)
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode("utf-8", "replace")

ok, fail = 0, []
for rel in sorted(set(FILES)):
    full = os.path.join(ROOT, rel)
    if not os.path.exists(full):
        fail.append((rel, "local missing")); continue
    raw = open(full, "rb").read()
    code, res = api(rel, "PUT", raw)
    if code in (200, 201):
        ok += 1; print(f"OK   {rel}")
    else:
        fail.append((rel, str(code) + " " + str(res)[:200])); print(f"FAIL {rel} {code}")

print(f"\nUploaded {ok}/{len(set(FILES))}")
if fail:
    print("Failures:")
    for f in fail: print("  ", f)
    sys.exit(1)
