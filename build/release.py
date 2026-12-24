# -*- coding: utf-8 -*-
"""
rainNote · 手机端「发布」脚本
作用：构建 APK（可选）→ 提交推送源码 → 创建 GitHub Release → 上传 APK 附件
用法（在 phone 目录）：
  python build\\release.py                    构建 + 发布当前版本（读 AndroidManifest.xml 的 versionName）
  python build\\release.py --skip-build       跳过构建（直接用 build\\rainNote-v<ver>.apk）
  python build\\release.py --title "说明"     自定义 Release 标题
  python build\\release.py --notes-file a.txt 用文件内容作为更新说明
令牌：优先环境变量 GITHUB_TOKEN；否则从本机 git 凭据管理器读取（Windows 已登录 GitHub 时可直接用）
"""
import os
import re
import sys
import json
import shutil
import subprocess
import urllib.request
import urllib.error
import urllib.parse
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))  # phone/
OWNER = os.environ.get("RAINNOTE_UPDATE_OWNER", "xghgujchy")
REPO = os.environ.get("RAINNOTE_UPDATE_REPO", "rainNote-phone")
MANIFEST = os.path.join(ROOT, "app", "src", "main", "AndroidManifest.xml")
API = "https://api.github.com"


def log(m):
    print("[release] " + m, flush=True)


def read_version():
    with open(MANIFEST, "r", encoding="utf-8") as f:
        txt = f.read()
    m = re.search(r'android:versionName="([^"]+)"', txt)
    return m.group(1) if m else "1.0.0"


def run(cmd, cwd=ROOT, check=False):
    p = subprocess.run(cmd, cwd=cwd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, encoding="utf-8", errors="replace")
    if check and p.returncode != 0:
        raise RuntimeError("命令失败: %s\n%s" % (" ".join(cmd), p.stdout[-800:]))
    return p


def find_bash():
    """返回 Git Bash 的 bash.exe。

    注意：Windows 10/11 的 PATH 里通常有 WindowsApps\\bash.exe（WSL），
    它看不懂 "D:/..." 这种 Windows 路径，必须改用 Git 自带的 MSYS bash。
    """
    cands = []
    if os.environ.get("RAINNOTE_BASH"):
        cands.append(os.environ["RAINNOTE_BASH"])
    git = shutil.which("git")
    if git:
        # git.exe 通常在 <Git>\\cmd\\git.exe 或 <Git>\\bin\\git.exe
        g = os.path.dirname(os.path.dirname(os.path.abspath(git)))
        cands += [os.path.join(g, "bin", "bash.exe"), os.path.join(g, "usr", "bin", "bash.exe")]
    cands += [
        r"C:\Program Files\Git\bin\bash.exe",
        r"C:\Program Files\Git\usr\bin\bash.exe",
        r"C:\Program Files (x86)\Git\bin\bash.exe",
    ]
    for c in cands:
        if c and os.path.isfile(c):
            return c
    return "bash"


def get_token():
    tok = os.environ.get("GITHUB_TOKEN", "").strip()
    if tok:
        return tok
    # 从 git 凭据管理器读取（不落盘、不打印）
    try:
        p = subprocess.run(["git", "credential", "fill"], input="protocol=https\nhost=github.com\n\n",
                           stdout=subprocess.PIPE, text=True, encoding="utf-8", timeout=15)
        for line in p.stdout.splitlines():
            if line.startswith("password="):
                return line[len("password="):].strip()
    except Exception:
        pass
    return ""


def api(method, path, token, body=None, raw=None, content_type=None):
    url = path if path.startswith("http") else API + path
    headers = {
        "Authorization": "Bearer " + token,
        "User-Agent": "rainNote-Releaser",
        "Accept": "application/vnd.github+json",
        "X-GitHub-Api-Version": "2022-11-28",
    }
    data = None
    if raw is not None:
        data = raw
        headers["Content-Type"] = content_type or "application/octet-stream"
        headers["Content-Length"] = str(len(raw))
    elif body is not None:
        data = json.dumps(body).encode("utf-8")
        headers["Content-Type"] = "application/json"
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=120) as r:
            txt = r.read().decode("utf-8", "replace")
            status = r.status
    except urllib.error.HTTPError as e:
        txt = e.read().decode("utf-8", "replace")
        status = e.code
    try:
        return status, json.loads(txt) if txt else None, txt
    except Exception:
        return status, None, txt


def git_step(version, token):
    remote = "https://github.com/%s/%s.git" % (OWNER, REPO)
    st = run(["git", "status", "--porcelain"]).stdout.strip()
    if not st:
        log("源码没有改动，跳过提交")
        return True
    log("提交源码改动…")
    run(["git", "add", "-A"], check=True)
    run(["git", "commit", "-m", "release: v" + version], check=True)
    # 用带令牌的地址推送，避免交互式登录；失败则回退本机 git 凭据
    url = "https://x-access-token:%s@github.com/%s/%s.git" % (urllib.parse.quote(token, safe=""), OWNER, REPO)
    p = run(["git", "push", url, "HEAD:main"])
    if p.returncode != 0:
        log("令牌推送失败，尝试使用本机 git 凭据推送…")
        p = run(["git", "push", remote, "HEAD:main"])
    if p.returncode != 0:
        log("git push 失败: " + p.stdout[-400:])
        return False
    log("源码已推送")
    return True


def release_step(version, apk, token, title, notes_file):
    tag = "v" + version
    if notes_file and os.path.exists(notes_file):
        body = open(notes_file, "r", encoding="utf-8").read()
    else:
        body = ("rainNote 安卓端 v%s\n\n"
                "- 新增「设置 → 软件更新」：启动时静默检查 GitHub Releases，发现新版本可一键下载并安装 APK\n"
                "- 新增设置页（右上角齿轮进入）\n\n"
                "安装包：下载 rainNote-v%s.apk 安装到手机即可（Android 7.0+）" % (version, version))

    st, js, txt = api("GET", "/repos/%s/%s/releases/tags/%s" % (OWNER, REPO, tag), token)
    if st == 200 and js and js.get("id"):
        log("已存在 %s 的 Release，先删除旧记录…" % tag)
        api("DELETE", "/repos/%s/%s/releases/%s" % (OWNER, REPO, js["id"]), token)
        rst, rjs, _ = api("GET", "/repos/%s/%s/git/ref/tags/%s" % (OWNER, REPO, tag), token)
        if rst == 200 and rjs and rjs.get("ref"):
            api("DELETE", "/repos/%s/%s/git/refs/tags/%s" % (OWNER, REPO, tag), token)

    log("创建 Release %s…" % tag)
    st, rel, txt = api("POST", "/repos/%s/%s/releases" % (OWNER, REPO), token, body={
        "tag_name": tag, "target_commitish": "main", "name": title, "body": body, "draft": False, "prerelease": False,
    })
    if st != 201 or not rel or not rel.get("id"):
        log("创建 Release 失败: HTTP %s %s" % (st, txt[:300]))
        return False
    log("Release 已创建: " + str(rel.get("html_url", "")))

    with open(apk, "rb") as f:
        data = f.read()
    log("上传 APK %s (%.1f KB)…" % (os.path.basename(apk), len(data) / 1024.0))
    up_url = rel["upload_url"].split("{")[0] + "?name=" + urllib.parse.quote(os.path.basename(apk))
    st, up, txt = api("POST", up_url, token, raw=data, content_type="application/vnd.android.package-archive")
    if st != 201:
        log("上传失败: HTTP %s %s" % (st, txt[:300]))
        return False
    log("上传完成: " + str((up or {}).get("browser_download_url", "(ok)")))
    log("发布成功 → " + str(rel.get("html_url", "")))
    return True


def main():
    args = sys.argv[1:]
    skip_build = "--skip-build" in args
    title = None
    notes_file = None
    if "--title" in args:
        title = args[args.index("--title") + 1]
    if "--notes-file" in args:
        notes_file = args[args.index("--notes-file") + 1]

    version = read_version()
    log("版本: " + version + "  仓库: %s/%s" % (OWNER, REPO))

    if not skip_build:
        bash = find_bash()
        log("构建 APK（%s build/build-apk.sh）…" % bash)
        # 交给 MSYS/Git Bash 的路径必须用正斜杠，否则 "D:\8153\..." 的反斜杠会被 bash 吃掉
        script = os.path.join(ROOT, "build", "build-apk.sh").replace("\\", "/")
        p = run([bash, script])
        if p.returncode != 0:
            print(p.stdout[-1200:])
            raise SystemExit("构建失败")
    apk = os.path.join(ROOT, "build", "rainNote-v%s.apk" % version)
    if not os.path.exists(apk):
        raise SystemExit("未找到 APK: %s\n请先执行 bash build/build-apk.sh（版本 %s）" % (apk, version))
    # 校验 APK 内确实是最新 dex
    with zipfile.ZipFile(apk) as z:
        if "classes.dex" not in z.namelist():
            raise SystemExit("APK 内容异常：缺少 classes.dex")
    log("APK: %s (%.0f KB)" % (apk, os.path.getsize(apk) / 1024.0))

    token = get_token()
    if not token:
        raise SystemExit("没有找到 GitHub 令牌。请设置环境变量 GITHUB_TOKEN（需要 repo 权限）后重试。")

    if not git_step(version, token):
        raise SystemExit("推送源码失败")
    if not release_step(version, apk, token, title or ("rainNote v" + version), notes_file):
        raise SystemExit("发布失败")
    log("全部完成。手机端「设置 → 软件更新」现在应能检测到 v" + version)


if __name__ == "__main__":
    import urllib.parse
    main()
