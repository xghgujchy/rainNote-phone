# -*- coding: utf-8 -*-
"""
rainNote · 手机端：从 git 跟踪中移除旧版 APK（保留本地文件），防止仓库体积继续变大。

用法（在 phone 目录）：
  python build\\clean-old-apk.py              # 只取消跟踪比当前版本旧的 APK，并提交
  python build\\clean-old-apk.py --dry-run    # 只列出将取消跟踪的文件，不执行
  python build\\clean-old-apk.py --push       # 取消跟踪并提交后，顺带推送到 main

说明：
  - 只执行 `git rm --cached`，工作区里的 APK 文件不会被删除；
  - 当前版本（AndroidManifest.xml 的 versionName）对应的 APK 会保留跟踪；
  - 已发布的 GitHub Release 附件不受影响（Release 存的是独立的上传副本）；
  - 历史提交里仍留有旧 APK，本脚本不重写历史，只保证之后不再膨胀。
"""
import os
import re
import subprocess
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MANIFEST = os.path.join(ROOT, "app", "src", "main", "AndroidManifest.xml")
REPO = os.environ.get("RAINNOTE_UPDATE_REPO", "rainNote-phone")


def log(m):
    print("[clean] " + m, flush=True)


def run(cmd):
    return subprocess.run(cmd, cwd=ROOT, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                          text=True, encoding="utf-8", errors="replace")


def read_version():
    with open(MANIFEST, "r", encoding="utf-8") as f:
        m = re.search(r'android:versionName="([^"]+)"', f.read())
    return m.group(1) if m else "0.0.0"


def vkey(v):
    parts = []
    for x in re.split(r"[.\-+]", v):
        parts.append(int(x) if x.isdigit() else 0)
    return tuple(parts)


def main():
    args = sys.argv[1:]
    dry = "--dry-run" in args
    do_push = "--push" in args
    cur = read_version()
    log("当前版本: %s" % cur)

    tracked = run(["git", "ls-files", "build"]).stdout.splitlines()
    olds = []
    for f in tracked:
        f = f.strip()
        m = re.match(r"^build/rainNote-v(.+)\.apk$", f)
        if not m:
            continue
        if vkey(m.group(1)) < vkey(cur):
            olds.append(f)
    if not olds:
        log("没有需要取消跟踪的旧 APK（保留当前版本 rainNote-v%s.apk）" % cur)
        return

    log("将取消跟踪（文件保留在本地）:")
    for f in olds:
        log("  - " + f)
    if dry:
        log("--dry-run 模式，未执行任何改动")
        return

    r = run(["git", "rm", "--cached", "--ignore-unmatch"] + olds)
    log(r.stdout.strip() or "已取消跟踪")

    r = run(["git", "status", "--porcelain"])
    if not r.stdout.strip():
        log("没有需要提交的改动")
        return

    msg = "chore: 停止跟踪旧版 APK（保留当前 v%s）" % cur
    r = run(["git", "add", "-A"])
    r = run(["git", "commit", "-m", msg])
    if r.returncode != 0:
        log("提交失败:\n" + r.stdout[-400:])
        sys.exit(1)
    log("已提交: " + msg)

    if do_push:
        r = run(["git", "push", "origin", "HEAD:main"])
        if r.returncode != 0:
            log("推送失败（可能需要登录或 token）:\n" + r.stdout[-400:])
            log("可稍后手动执行: git push origin main")
            sys.exit(1)
        log("已推送到 https://github.com/xghgujchy/%s" % REPO)
    else:
        log("尚未推送，执行以下命令即可上传: git push origin main")


if __name__ == "__main__":
    main()
