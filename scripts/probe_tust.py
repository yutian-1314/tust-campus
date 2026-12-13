#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
天津科技大学教务系统 · 只读探测脚本（开发工具，不打进 APK）

用途：在能访问教务系统的网络里（通常是校园网）把登录页、跳转链、
表单字段、验证码地址、页面上的关键链接抓下来，供适配层开发分析。

★ 默认只读：不提交任何账号密码，不修改任何数据。

用法：
    python probe_tust.py                        # 探测内置的几个候选地址
    python probe_tust.py --base https://xxx     # 只探测指定地址
    python probe_tust.py --out probe_out        # 指定输出目录

输出：probe_out/ 下的 html / 图片 / summary.txt
"""

import argparse
import http.cookiejar
import os
import re
import ssl
import sys
import urllib.error
import urllib.parse
import urllib.request

UA = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
      "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36")

# 候选入口：校内可能走 46110 端口，校外 443 会被网关拦（access_forbidden）
DEFAULT_BASES = [
    "https://jwxtxs.tust.edu.cn",
    "http://jwxtxs.tust.edu.cn:46110",
    "http://jwxtxs.tust.edu.cn",
]

CAS_LOGIN = "http://id.tust.edu.cn/authserver/login"

KEYWORDS = ("教务", "选课", "成绩", "课表", "考试", "登录", "空闲", "教室", "一卡通", "校园卡")


class Probe:
    def __init__(self, out_dir):
        self.out = out_dir
        os.makedirs(out_dir, exist_ok=True)
        self.jar = http.cookiejar.CookieJar()
        ctx = ssl.create_default_context()
        ctx.check_hostname = False
        ctx.verify_mode = ssl.CERT_NONE  # 学校站点常见证书链不完整，探测阶段不因证书中断
        self.opener = urllib.request.build_opener(
            urllib.request.HTTPCookieProcessor(self.jar),
            urllib.request.HTTPSHandler(context=ctx),
        )
        self.lines = []

    def say(self, text=""):
        print(text)
        self.lines.append(text)

    def get(self, url, referer=None, max_hops=8):
        """跟随重定向，返回 (body, [(url, status, location), ...])"""
        chain = []
        cur = url
        for _ in range(max_hops):
            headers = {"User-Agent": UA}
            if referer:
                headers["Referer"] = referer
            req = urllib.request.Request(cur, headers=headers)
            try:
                resp = self.opener.open(req, timeout=20)
            except urllib.error.HTTPError as e:
                resp = e
            except Exception as e:
                chain.append((cur, "ERR", str(e)))
                return None, chain
            status = resp.getcode()
            loc = resp.headers.get("Location")
            body = resp.read()
            chain.append((cur, status, loc or ""))
            if status in (301, 302, 303, 307, 308) and loc:
                cur = urllib.parse.urljoin(cur, loc)
                continue
            return body, chain
        return None, chain

    def save(self, name, body):
        path = os.path.join(self.out, name)
        with open(path, "wb") as f:
            f.write(body)
        return path

    # ---------- 解析 ----------

    @staticmethod
    def decode(body):
        for enc in ("utf-8", "gbk", "gb18030"):
            try:
                return body.decode(enc)
            except UnicodeDecodeError:
                continue
        return body.decode("utf-8", "replace")

    @staticmethod
    def title(html):
        m = re.search(r"<title[^>]*>(.*?)</title>", html, re.S | re.I)
        return re.sub(r"\s+", " ", m.group(1)).strip() if m else ""

    @staticmethod
    def forms(html):
        out = []
        for m in re.finditer(r"<form\b([^>]*)>(.*?)</form>", html, re.S | re.I):
            attrs, inner = m.group(1), m.group(2)
            action = re.search(r'action\s*=\s*["\']?([^"\'\s>]+)', attrs, re.I)
            method = re.search(r'method\s*=\s*["\']?([^"\'\s>]+)', attrs, re.I)
            fields = []
            for f in re.finditer(r"<(input|select|textarea)\b([^>]*)>", inner, re.I):
                tag, fattrs = f.group(1).lower(), f.group(2)
                name = re.search(r'name\s*=\s*["\']?([^"\'\s>]+)', fattrs, re.I)
                ftype = re.search(r'type\s*=\s*["\']?([^"\'\s>]+)', fattrs, re.I)
                value = re.search(r'value\s*=\s*["\']([^"\']*)', fattrs, re.I)
                if name:
                    fields.append((name.group(1), (ftype.group(1) if ftype else tag),
                                   value.group(1) if value else ""))
            out.append({
                "action": action.group(1) if action else "",
                "method": (method.group(1) if method else "get").upper(),
                "fields": fields,
            })
        return out

    @staticmethod
    def links(html, base):
        out = []
        for m in re.finditer(r"<a\b[^>]*href\s*=\s*[\"']([^\"']+)[\"'][^>]*>(.*?)</a>", html, re.S | re.I):
            href, text = m.group(1), re.sub(r"<[^>]+>", "", m.group(2))
            text = re.sub(r"\s+", " ", text).strip()
            out.append((urllib.parse.urljoin(base, href), text))
        return out

    @staticmethod
    def scripts(html, base):
        return [urllib.parse.urljoin(base, m.group(1))
                for m in re.finditer(r"<script\b[^>]*src\s*=\s*[\"']([^\"']+)[\"']", html, re.I)]

    @staticmethod
    def images(html, base):
        return [urllib.parse.urljoin(base, m.group(1))
                for m in re.finditer(r"<img\b[^>]*src\s*=\s*[\"']([^\"']+)[\"']", html, re.I)]

    # ---------- 流程 ----------

    def report(self, label, url, body, chain):
        self.say("\n==== %s ====" % label)
        for u, status, loc in chain:
            self.say("  %s  %s%s" % (status, u, ("  -> " + loc) if loc else ""))
        if body is None:
            self.say("  （无响应体：连接失败或被拦截）")
            return None
        html = self.decode(body)
        self.say("  标题: %s" % (self.title(html) or "(无)"))
        self.say("  大小: %d 字节" % len(body))
        if "access_forbidden" in " ".join(u for u, _, _ in chain):
            self.say("  ★ 被网关拦截（access_forbidden）：当前网络不在校园网内")
        for i, form in enumerate(self.forms(html)):
            self.say("  表单#%d %s %s" % (i, form["method"], form["action"]))
            for name, ftype, value in form["fields"]:
                shown = value if len(value) <= 40 else value[:40] + "…"
                self.say("      - %-22s %-10s %s" % (name, ftype, shown))
        base = chain[-1][0] if chain else url
        interesting = [(u, t) for u, t in self.links(html, base)
                       if any(k in t for k in KEYWORDS) or any(k in u for k in KEYWORDS)]
        for u, t in interesting[:40]:
            self.say("  链接: %-40s %s" % (t[:40], u))
        for s in self.scripts(html, base)[:15]:
            self.say("  脚本: %s" % s)
        return html, base

    def run(self, bases, probe_cas):
        for base in bases:
            self.say("\n########## 探测 %s ##########" % base)
            for label, path in (("根路径", "/"), ("登录页", "/login")):
                url = base.rstrip("/") + path
                body, chain = self.get(url)
                tag = re.sub(r"[^a-zA-Z0-9]+", "_", base) + path.replace("/", "_")
                if body is not None:
                    self.save("page_%s.html" % tag, body)
                res = self.report("%s %s" % (base, label), url, body, chain)
                if res:
                    html, page_base = res
                    for img in self.images(html, page_base):
                        if "captcha" in img.lower() or "verify" in img.lower() or "code" in img.lower():
                            self.say("  ★ 疑似验证码图片: %s" % img)
                            ibody, _ = self.get(img, referer=page_base)
                            if ibody:
                                ext = ".jpg" if not img.lower().endswith(".png") else ".png"
                                self.save("captcha_%s%s" % (tag, ext), ibody)
                                self.say("    已保存验证码图片")

        if probe_cas:
            self.say("\n########## 统一身份认证 %s ##########" % CAS_LOGIN)
            body, chain = self.get(CAS_LOGIN)
            if body is not None:
                self.save("page_cas_login.html", body)
            res = self.report("CAS 登录页", CAS_LOGIN, body, chain)
            if res:
                html, page_base = res
                for img in self.images(html, page_base):
                    if "captcha" in img.lower() or "code" in img.lower():
                        self.say("  ★ 疑似验证码图片: %s" % img)
                        ibody, _ = self.get(img, referer=page_base)
                        if ibody:
                            self.save("captcha_cas.jpg", ibody)
                            self.say("    已保存验证码图片")

        self.say("\n########## Cookie ##########")
        for c in self.jar:
            self.say("  %s = %s (domain=%s)" % (c.name, c.value[:24], c.domain))

        with open(os.path.join(self.out, "summary.txt"), "w", encoding="utf-8") as f:
            f.write("\n".join(self.lines))
        self.say("\n摘要已写入 %s" % os.path.join(self.out, "summary.txt"))


def main():
    ap = argparse.ArgumentParser(description="天津科技大学教务系统只读探测")
    ap.add_argument("--base", action="append", help="只探测指定地址，可重复传入")
    ap.add_argument("--out", default="probe_out", help="输出目录")
    ap.add_argument("--no-cas", action="store_true", help="跳过统一身份认证探测")
    args = ap.parse_args()

    bases = args.base or DEFAULT_BASES
    Probe(args.out).run(bases, probe_cas=not args.no_cas)
    return 0


if __name__ == "__main__":
    sys.exit(main())
