# -*- coding: utf-8 -*-
"""天津科技大学统一身份认证（CAS）适配层。

只依赖标准库（Chaquopy 运行时没有第三方包），网络走 urllib，不复用 vendor 的
requests.py —— 它那个 `sess.post(data=dict)` 并不真正送出表单（见 DEVELOPMENT.md）。

登录链路（依据 id.tust.edu.cn 登录页、login.js、encrypt.js 实测整理）：
    1. GET  /authserver/login[?service=...]        取登录页：会话 cookie、
                                                   #pwdEncryptSalt、execution、lt
    2. GET  /authserver/checkNeedCaptcha.htl?username=学号
                                                   -> {isNeed, isNeedActive}
       isNeed=true 时本部署 captchaSwitch=2，页面会改弹「滑动验证码」；
       滑块必须人工完成，这里只上报，由 App 拉起 WebView 让用户自己拖。
    3. password = base64(AES-128-CBC-PKCS7(randomString(64) + 明文,
                                           key=pwdEncryptSalt, iv=randomString(16)))
    4. POST /authserver/login[?service=...]        字段见 _login_fields()

对外接口一律返回 JSON 字符串，Kotlin 侧直接解析（与 urp_bridge 的约定一致）。
"""

import http.cookiejar
import json
import os
import random
import re
import ssl
import urllib.error
import urllib.parse
import urllib.request

import aes_cbc

AUTH_BASE = "https://id.tust.edu.cn/authserver"
LOGIN_URL = AUTH_BASE + "/login"
CHECK_CAPTCHA_URL = AUTH_BASE + "/checkNeedCaptcha.htl"
SLIDER_CAPTCHA_URL = AUTH_BASE + "/common/toSliderCaptcha.htl"
# 多因子认证（密码通过后还要再验一次）
MFA_VIEW_URL = AUTH_BASE + "/reAuthCheck/reAuthLoginView.do?isMultifactor=true"
MFA_SUBMIT_URL = AUTH_BASE + "/reAuthCheck/reAuthSubmit.do"
MFA_SEND_CODE_URL = AUTH_BASE + "/dynamicCode/getDynamicCodeByReauth.do"

# reAuthType -> 验证码类型名（见 mobile-reAuth.js 的 sendDynamicCodeByPhone）
#   3 短信 / 4 微信 / 5 今日校园 / 11 邮箱 / 12 钉钉 / 13 WeLink / 15 微信服务号
MFA_CODE_TYPES = {
    "sms": ("3", "reAuthDynamicCodeType"),
    "wechat": ("4", "reAuthWChatDynamicCodeType"),
    "cpdaily": ("5", "reAuthCpdailyDynamicCodeType"),
    "email": ("11", "reAuthEmailDynamicCodeType"),
    "dingtalk": ("12", "reAuthDingTalkDynamicCodeType"),
    "welink": ("13", "reAuthWeLinkDynamicCodeType"),
    "wechat_service": ("15", "reAuthWeChatServiceDynamicCodeType"),
}
# reAuthType -> 给人看的方式名
MFA_TYPE_NAMES = {
    "2": "密码", "3": "短信验证码", "4": "微信验证码", "5": "今日校园验证码",
    "6": "扫码", "7": "密保问题", "10": "数盾OTP令牌", "11": "邮箱验证码",
    "12": "钉钉验证码", "13": "WeLink验证码", "15": "微信服务号验证码",
    "18": "实人认证", "19": "信任设备确认", "20": "扫码",
}

UA = ("Mozilla/5.0 (Linux; Android 15; BKQ-AN10) AppleWebKit/537.36 "
      "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36")

# encrypt.js 里的 $aes_chars，随机前后缀必须用同一套字符集
_AES_CHARS = "ABCDEFGHJKMNPQRSTWXYZabcdefhijkmnprstwxyz2345678"
# 明文密码前要拼 64 个随机字符，服务端按固定长度截掉
_PREFIX_LEN = 64
_IV_LEN = 16

_COOKIE_FILE = "cas_cookies.lwp"

_jar = None
_opener = None
_cookie_path = ""
_last_chain = []
# 最近一次落到多因子认证页的地址，mfa_* 系列接口靠它取 reAuthParams
_mfa_url = ""
# 为 True 时不跟随跳往其它域名的 302（目标系统可能只在校园网内可达）
_stop_offsite = False


# ───────────────────────── 基础设施 ─────────────────────────

def configure(cookie_dir):
    """注入 cookie 落盘目录。必须早于任何登录调用（App 启动时调用一次）。"""
    global _cookie_path, _jar, _opener
    if cookie_dir:
        os.makedirs(cookie_dir, exist_ok=True)
        _cookie_path = os.path.join(cookie_dir, _COOKIE_FILE)
    _jar = None
    _opener = None


def reset_session():
    """丢弃内存中的 Cookie 会话，下次请求从磁盘重新加载。"""
    global _jar, _opener
    _jar = None
    _opener = None


def _session():
    global _jar, _opener
    if _opener is not None:
        return _opener
    _jar = http.cookiejar.MozillaCookieJar(_cookie_path or None)
    if _cookie_path and os.path.exists(_cookie_path):
        try:
            _jar.load(ignore_discard=True, ignore_expires=True)
        except Exception:
            pass  # 损坏的 cookie 文件不应阻塞启动，按未登录处理
    _opener = urllib.request.build_opener(
        urllib.request.HTTPCookieProcessor(_jar),
        _RecordingRedirects(_last_chain),
        urllib.request.HTTPSHandler(context=ssl.create_default_context()),
    )
    return _opener


class _RecordingRedirects(urllib.request.HTTPRedirectHandler):
    """记录跳转链，便于判断「是否拿到了 ticket」「是否被赶去改密码」。"""

    def __init__(self, sink):
        self.sink = sink

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        self.sink.append((req.get_full_url(), code, newurl))
        if _stop_offsite:
            # 目标系统可能只在校园网内可达（例如教务系统校外返回 403），
            # 这里不追出去，保留 302 让上层自己拿 ticket。
            host0 = urllib.parse.urlparse(req.get_full_url()).hostname or ""
            host1 = urllib.parse.urlparse(newurl).hostname or ""
            if host1 and host1 != host0:
                return None
        return super().redirect_request(req, fp, code, msg, headers, newurl)


def _save_cookies():
    if not _cookie_path or _jar is None:
        return
    try:
        _jar.save(ignore_discard=True, ignore_expires=True)
    except Exception:
        pass


def _request(url, data=None, referer=None, timeout=20, offsite_stop=False):
    """返回 (status, final_url, body_bytes)；失败抛异常。

    offsite_stop=True 时，遇到跳往其它域名的 302 就不再跟随。
    """
    global _stop_offsite
    _session()
    del _last_chain[:]
    headers = {"User-Agent": UA, "Accept-Language": "zh-CN,zh;q=0.9"}
    if referer:
        headers["Referer"] = referer
    body = None
    if data is not None:
        body = urllib.parse.urlencode(data, encoding="utf-8").encode("utf-8")
        headers["Content-Type"] = "application/x-www-form-urlencoded; charset=UTF-8"
    req = urllib.request.Request(url, data=body, headers=headers)
    _stop_offsite = offsite_stop
    try:
        resp = _opener.open(req, timeout=timeout)
    except urllib.error.HTTPError as e:
        resp = e  # 4xx/5xx 也带响应体，交给上层判断
    finally:
        _stop_offsite = False
    status = resp.getcode()
    raw = resp.read()
    return status, resp.geturl(), raw


def _text(raw):
    for enc in ("utf-8", "gbk", "gb18030"):
        try:
            return raw.decode(enc)
        except UnicodeDecodeError:
            continue
    return raw.decode("utf-8", "replace")


def _ok(**kw):
    kw.setdefault("ok", True)
    return json.dumps(kw, ensure_ascii=False)


def _fail(status, message, **kw):
    kw.update(ok=False, status=status, message=message)
    return json.dumps(kw, ensure_ascii=False)


# ───────────────────────── 页面解析 ─────────────────────────

def _attr(html, pattern):
    m = re.search(pattern, html, re.I | re.S)
    return m.group(1).strip() if m else ""


def parse_login_page(html):
    """从登录页 HTML 里取登录必需的东西。"""
    return {
        "salt": _attr(html, r'id="pwdEncryptSalt"[^>]*value="([^"]*)"')
                or _attr(html, r'value="([^"]*)"[^>]*id="pwdEncryptSalt"'),
        "execution": _attr(html, r'name="execution"[^>]*value="([^"]*)"')
                     or _attr(html, r'value="([^"]*)"[^>]*name="execution"'),
        "lt": _attr(html, r'name="lt"[^>]*value="([^"]*)"'),
        "captcha_switch": _attr(html, r'var\s+captchaSwitch\s*=\s*"([^"]*)"'),
        "action": _attr(html, r'<form[^>]*id="pwdFromId"[^>]*action="([^"]*)"'),
    }


def _error_text(html):
    """登录失败时服务端会把提示渲染在 #showErrorTip / #formErrorTip 里。"""
    for pat in (r'id="showErrorTip"[^>]*>(.*?)</span>',
                r'id="formErrorTip"[^>]*>(.*?)</',
                r'class="form-error[^"]*"[^>]*>(.*?)</'):
        m = re.search(pat, html, re.I | re.S)
        if m:
            text = re.sub(r"<[^>]+>", "", m.group(1))
            text = re.sub(r"\s+", " ", text).strip()
            if text:
                return text
    # 兜底：页面里常见的错误措辞
    for kw in ("密码错误", "用户名或密码", "账号或密码", "验证码错误", "已被锁定", "请先激活"):
        if kw in html:
            return kw
    return ""


# ───────────────────────── 密码加密 ─────────────────────────

def _random_string(n):
    return "".join(random.choice(_AES_CHARS) for _ in range(n))


def encrypt_password(password, salt):
    """复刻 encrypt.js：encryptAES(randomString(64)+密码, key=salt, iv=randomString(16))。

    salt 为空时 encrypt.js 直接返回明文，这里保持一致（服务端行为未知时不擅自加密）。
    """
    if not salt:
        return password
    key = salt.strip().encode("utf-8")
    if len(key) not in (16, 24, 32):
        raise ValueError("pwdEncryptSalt 长度异常：%d 字节" % len(key))
    iv = _random_string(_IV_LEN).encode("utf-8")
    plain = (_random_string(_PREFIX_LEN) + password).encode("utf-8")
    return aes_cbc.encrypt_b64(plain, key, iv)


def _login_fields(account, encrypted, page, captcha=""):
    return {
        "username": account,
        "password": encrypted,
        "captcha": captcha,
        "_eventId": "submit",
        "cllt": "userNameLogin",
        "dllt": "generalLogin",
        "lt": page.get("lt", ""),
        "execution": page.get("execution", "e1s1"),
    }


# ───────────────────────── 对外接口 ─────────────────────────

def check_need_captcha(account):
    """是否需要验证码（isNeed）与是否需要激活（isNeedActive）。"""
    url = CHECK_CAPTCHA_URL + "?" + urllib.parse.urlencode({"username": account})
    status, _, raw = _request(url, referer=LOGIN_URL)
    try:
        data = json.loads(_text(raw))
    except Exception:
        return {"is_need": False, "is_need_active": False, "raw": _text(raw)[:200]}
    return {
        "is_need": bool(data.get("isNeed")),
        "is_need_active": bool(data.get("isNeedActive")),
        "http": status,
    }


def login_prepare(account="", service=""):
    """只取登录页 + 验证码判定，不提交密码。

    用途：WebView 兜底前先判断会不会弹滑块；也用于探测 salt 是否变化。
    """
    url = LOGIN_URL + ("?" + urllib.parse.urlencode({"service": service}) if service else "")
    try:
        status, final, raw = _request(url)
    except Exception as e:
        return _fail("network", "连接统一身份认证失败：%s" % e)
    page = parse_login_page(_text(raw))
    out = {
        "http": status,
        "final_url": final,
        "salt_present": bool(page["salt"]),
        "captcha_switch": page["captcha_switch"],
    }
    if account:
        try:
            out.update(check_need_captcha(account))
        except Exception as e:
            out["captcha_check_error"] = str(e)
    return _ok(**out)


def login(account, password, service="", captcha=""):
    """完整登录。返回 JSON：ok / status / message / ticket / redirect。"""
    global _mfa_url
    url = LOGIN_URL + ("?" + urllib.parse.urlencode({"service": service}) if service else "")
    try:
        status, final, raw = _request(url)
    except Exception as e:
        return _fail("network", "连接统一身份认证失败：%s" % e)
    page = parse_login_page(_text(raw))
    if not page["salt"]:
        # 已经是登录态时 CAS 会直接跳走，不会再给登录页
        if _last_chain:
            return _ok(status="already_logged_in",
                       message="已登录，无需重复登录",
                       redirect=_last_chain[-1][2])
        return _fail("no_login_page", "没拿到登录页（HTTP %s），可能被网关拦截" % status)

    try:
        need = check_need_captcha(account)
    except Exception as e:
        return _fail("network", "验证码判定失败：%s" % e)
    if need.get("is_need_active"):
        return _fail("need_active", "该账号需要先在统一身份认证里激活",
                     slider_url=SLIDER_CAPTCHA_URL)
    if need.get("is_need") and page["captcha_switch"] == "2":
        # 滑块只能人工拖，交给 App 的 WebView 兜底
        return _fail("need_captcha", "需要完成滑动验证码，请在弹出的页面里手动完成",
                     slider_url=SLIDER_CAPTCHA_URL, login_url=url)

    try:
        encrypted = encrypt_password(password, page["salt"])
    except Exception as e:
        return _fail("encrypt", "密码加密失败：%s" % e)

    try:
        status, final, raw = _request(url, data=_login_fields(account, encrypted, page, captcha),
                                      referer=url)
    except Exception as e:
        return _fail("network", "提交登录失败：%s" % e)
    _save_cookies()

    html = _text(raw)
    ticket = ""
    for _, _, loc in _last_chain:
        m = re.search(r"[?&]ticket=([^&]+)", loc or "")
        if m:
            ticket = m.group(1)
    if ticket:
        return _ok(status="success", message="登录成功", ticket=ticket,
                   redirect=_last_chain[-1][2], service=service)

    # 密码已通过、但学校还要多因子认证：CAS 会把页面换成 reAuthCheck
    if "reAuth" in (final or "") or "reAuthParams" in html:
        _mfa_url = final or MFA_VIEW_URL
        params = parse_reauth_page(html)
        rt = str(params.get("reAuthType") or "")
        return _fail("need_mfa", "密码验证通过，还需完成多因子认证",
                     mfa_url=_mfa_url,
                     re_auth_type=rt,
                     type_name=MFA_TYPE_NAMES.get(rt, ""),
                     user_id=params.get("reAuthUserId", ""),
                     service=params.get("service") or "",
                     trust_supported=params.get("isSleepAccount") == "0")

    err = _error_text(html)
    low = (final or "").lower()
    if any(k in low for k in ("password", "pwd", "modify", "change")) and "login" not in low:
        return _fail("need_password_change",
                    "学校要求先修改密码（首次登录常见），请在浏览器里改一次再试",
                    redirect=final)
    if err:
        return _fail("bad_credentials", err, final_url=final)
    if status in (301, 302, 303, 307, 308):
        return _ok(status="success", message="登录成功（已跳转）",
                   redirect=_last_chain[-1][2] if _last_chain else final)
    return _fail("unknown", "登录结果无法判断（HTTP %s）" % status, final_url=final)


def enter_service(service, follow=False):
    """用现有 CAS 会话换 ticket 访问目标系统。

    follow=False（默认）只换票、不追进目标系统：教务系统在校外会被网关拦成 403，
    追过去毫无意义。校园网内或目标系统可达时传 follow=True，才会真正建立它的会话。
    """
    global _mfa_url
    url = LOGIN_URL + "?" + urllib.parse.urlencode({"service": service})
    try:
        status, final, raw = _request(url, offsite_stop=not follow)
    except Exception as e:
        return _fail("network", "访问目标系统失败：%s" % e)
    _save_cookies()
    html = _text(raw)
    if parse_login_page(html)["salt"]:
        return _fail("not_logged_in", "CAS 会话已失效，需要重新登录")
    if "reAuth" in (final or "") or "reAuthParams" in html:
        _mfa_url = final or MFA_VIEW_URL
        return _fail("need_mfa", "会话尚未完成多因子认证", mfa_url=_mfa_url)
    ticket = ""
    location = ""
    for _, _, loc in _last_chain:
        m = re.search(r"[?&]ticket=([^&]+)", loc or "")
        if m:
            ticket = m.group(1)
            location = loc
    if ticket:
        return _ok(status="ticket", ticket=ticket, location=location, http=status)
    return _ok(status="entered", final_url=final, http=status, body=html)


def parse_reauth_page(html):
    """取出多因子认证页注入的 `var reAuthParams = {...}`。

    用括号配对 + 跳过字符串内容的方式截取，避免值里出现的引号/花括号把 JSON 截断。
    """
    i = html.find("var reAuthParams")
    if i == -1:
        return {}
    j = html.find("{", i)
    if j == -1:
        return {}
    depth = 0
    in_str = False
    esc = False
    k = j
    while k < len(html):
        ch = html[k]
        if in_str:
            if esc:
                esc = False
            elif ch == "\\":
                esc = True
            elif ch == '"':
                in_str = False
        else:
            if ch == '"':
                in_str = True
            elif ch == "{":
                depth += 1
            elif ch == "}":
                depth -= 1
                if depth == 0:
                    break
        k += 1
    blob = html[j:k + 1]
    try:
        return json.loads(blob)
    except Exception:
        try:  # 页面偶尔带裸控制字符，清掉再试一次
            return json.loads(re.sub(r"[\x00-\x1f]", " ", blob))
        except Exception:
            return {}


def mfa_state():
    """读多因子认证页：当前验证方式、账号、是否支持「信任设备」。"""
    global _mfa_url
    url = _mfa_url or MFA_VIEW_URL
    try:
        status, final, raw = _request(url)
    except Exception as e:
        return _fail("network", "获取验证页失败：%s" % e)
    html = _text(raw)
    params = parse_reauth_page(html)
    if not params:
        return _fail("no_mfa_page", "没有拿到多因子认证页（HTTP %s）" % status, final_url=final)
    _mfa_url = final or url
    rt = str(params.get("reAuthType") or "")
    return _ok(re_auth_type=rt,
               type_name=MFA_TYPE_NAMES.get(rt, ""),
               user_id=params.get("reAuthUserId", ""),
               service=params.get("service") or "",
               is_multifactor=str(params.get("isMultifactor") or ""),
               trust_supported=params.get("isSleepAccount") == "0",
               ip_anomaly=params.get("ipAnomaly"),
               final_url=final)


def mfa_send_code(kind=""):
    """让学校发验证码。kind 留空则按页面当前的验证方式发。"""
    state = json.loads(mfa_state())
    if not state.get("ok"):
        return json.dumps(state, ensure_ascii=False)
    page_type = str(state.get("re_auth_type") or "")
    wanted = None
    if kind:
        for name, (t, _) in MFA_CODE_TYPES.items():
            if name == kind or t == kind:
                wanted = (name, t)
                break
        if wanted is None:
            return _fail("bad_kind", "不支持的验证码类型：%s" % kind)
        if wanted[1] != page_type:
            # 换验证方式要走页面的切换接口，这里不猜，直接告诉调用方当前可用哪种
            return _fail("type_mismatch",
                         "当前验证方式是「%s」，暂不支持切换到「%s」" % (
                             MFA_TYPE_NAMES.get(page_type, page_type), kind),
                         re_auth_type=page_type)
    code_type = None
    for name, (t, ct) in MFA_CODE_TYPES.items():
        if t == page_type:
            code_type = ct
            break
    if not code_type:
        return _fail("unsupported_type",
                     "当前验证方式「%s」不是验证码类，需要在页面里人工完成" % MFA_TYPE_NAMES.get(page_type, page_type),
                     re_auth_type=page_type)
    try:
        status, final, raw = _request(MFA_SEND_CODE_URL,
                                      data={"userName": state["user_id"],
                                            "authCodeTypeName": code_type},
                                      referer=_mfa_url or MFA_VIEW_URL)
    except Exception as e:
        return _fail("network", "发送验证码失败：%s" % e)
    try:
        data = json.loads(_text(raw))
    except Exception:
        return _fail("bad_response", "发送验证码的返回无法解析", body=_text(raw)[:200])
    if data.get("res") in ("success", "wechat_success", "cpdaily_success", "other_success"):
        return _ok(res=data.get("res"), message=data.get("returnMessage", ""),
                   mobile=data.get("mobile", ""), code_time=data.get("codeTime"))
    return _fail("send_failed", data.get("returnMessage") or "发送验证码失败", raw=data)


def mfa_submit(code, trust=True):
    """提交验证码完成多因子认证；trust=True 即「信任此设备」，之后同设备登录免二次验证。"""
    global _mfa_url
    state = json.loads(mfa_state())
    if not state.get("ok"):
        return json.dumps(state, ensure_ascii=False)
    payload = {
        "service": state.get("service") or "",
        "reAuthType": state.get("re_auth_type") or "",
        "isMultifactor": state.get("is_multifactor") or "true",
        "password": "",
        "dynamicCode": code,
        "uuid": "",
        "answer1": "",
        "answer2": "",
        "otpCode": "",
        "skipTmpReAuth": "true" if trust else "false",
    }
    try:
        status, final, raw = _request(MFA_SUBMIT_URL, data=payload,
                                      referer=_mfa_url or MFA_VIEW_URL)
    except Exception as e:
        return _fail("network", "提交验证失败：%s" % e)
    try:
        data = json.loads(_text(raw))
    except Exception:
        return _fail("bad_response", "提交验证的返回无法解析", body=_text(raw)[:200])
    if data.get("code") in ("reAuth_failed", "reAuth_unauthorized"):
        return _fail("mfa_failed", data.get("msg") or "验证码不正确或已失效", raw=data)
    _save_cookies()
    # 未知返回码不要当成成功：原样带出去，由调用方决定下一步
    submit_code = data.get("code")
    if submit_code not in (None, "", "success", "ok", "reAuth_success"):
        return _fail("mfa_unexpected", "服务端返回了预期外的结果", raw=data)

    # 前端成功后是回到 /login 换票，这里照做
    service = state.get("service") or ""
    url = LOGIN_URL + ("?" + urllib.parse.urlencode({"service": service}) if service else "")
    try:
        status, final, raw = _request(url, offsite_stop=True)
    except Exception as e:
        return _fail("network", "验证通过但换票失败：%s" % e)
    _save_cookies()
    html = _text(raw)
    ticket = ""
    for _, _, loc in _last_chain:
        m = re.search(r"[?&]ticket=([^&]+)", loc or "")
        if m:
            ticket = m.group(1)
    if "reAuth" in (final or "") or "reAuthParams" in html:
        _mfa_url = final or MFA_VIEW_URL
        return _fail("need_mfa", "验证码已提交，但会话仍未完成多因子认证",
                     mfa_url=_mfa_url, raw=data)
    if parse_login_page(html)["salt"]:
        return _fail("not_logged_in", "验证后仍未建立会话，需要重新登录", raw=data)
    return _ok(status="success", message="多因子认证通过", trust=trust,
               ticket=ticket, final_url=final, raw=data)


def mfa_notice(trust=True):
    """页面里的 doNotice：reAuthType=19，用于「信任此设备 / 仅本次登录」的收尾确认。"""
    global _mfa_url
    state = json.loads(mfa_state())
    if not state.get("ok"):
        return json.dumps(state, ensure_ascii=False)
    payload = {
        "service": state.get("service") or "",
        "reAuthType": "19",
        "isMultifactor": "true",
        "password": "", "dynamicCode": "", "uuid": "",
        "answer1": "", "answer2": "", "otpCode": "",
        "skipTmpReAuth": "true" if trust else "false",
    }
    try:
        status, final, raw = _request(MFA_SUBMIT_URL, data=payload,
                                      referer=_mfa_url or MFA_VIEW_URL)
    except Exception as e:
        return _fail("network", "收尾确认失败：%s" % e)
    try:
        data = json.loads(_text(raw))
    except Exception:
        data = {"_body": _text(raw)[:200]}
    _save_cookies()
    service = state.get("service") or ""
    url = LOGIN_URL + ("?" + urllib.parse.urlencode({"service": service}) if service else "")
    try:
        status2, final2, raw2 = _request(url, offsite_stop=True)
    except Exception as e:
        return _fail("network", "收尾后换票失败：%s" % e)
    _save_cookies()
    html = _text(raw2)
    ticket = ""
    for _, _, loc in _last_chain:
        m = re.search(r"[?&]ticket=([^&]+)", loc or "")
        if m:
            ticket = m.group(1)
    if "reAuth" in (final2 or "") or "reAuthParams" in html:
        _mfa_url = final2 or MFA_VIEW_URL
        return _fail("need_mfa", "收尾确认后仍需多因子认证", mfa_url=_mfa_url, raw=data)
    if parse_login_page(html)["salt"]:
        return _fail("not_logged_in", "收尾后仍未建立会话", raw=data)
    return _ok(status="success", message="多因子认证完成", trust=trust,
               ticket=ticket, final_url=final2, raw=data)


def session_state(service=""):
    """会话处于哪一步：login_required / need_mfa / ok。"""
    global _mfa_url
    url = LOGIN_URL + ("?" + urllib.parse.urlencode({"service": service}) if service else "")
    try:
        status, final, raw = _request(url)
    except Exception as e:
        return _fail("network", "检查会话失败：%s" % e)
    html = _text(raw)
    if parse_login_page(html)["salt"]:
        return _ok(state="login_required")
    if "reAuth" in (final or "") or "reAuthParams" in html:
        _mfa_url = final or MFA_VIEW_URL
        params = parse_reauth_page(html)
        rt = str(params.get("reAuthType") or "")
        return _ok(state="need_mfa", re_auth_type=rt,
                   type_name=MFA_TYPE_NAMES.get(rt, ""),
                   trust_supported=params.get("isSleepAccount") == "0",
                   mfa_url=_mfa_url)
    ticket = ""
    for _, _, loc in _last_chain:
        m = re.search(r"[?&]ticket=([^&]+)", loc or "")
        if m:
            ticket = m.group(1)
    return _ok(state="ok", ticket=ticket, final_url=final)


def session_alive(service=""):
    """会话是否完全可用（已过密码 + 多因子两步）。"""
    try:
        return json.loads(session_state(service)).get("state") == "ok"
    except Exception:
        return False


def fetch(url, referer=None):
    """带会话取任意页面（登录后抓课表/成绩用）。"""
    try:
        status, final, raw = _request(url, referer=referer)
    except Exception as e:
        return _fail("network", "请求失败：%s" % e)
    return _ok(http=status, final_url=final, body=_text(raw))


def cookies_json():
    _session()
    return json.dumps([
        {"name": c.name, "value": c.value, "domain": c.domain, "path": c.path}
        for c in _jar
    ], ensure_ascii=False)


def set_cookies(cookies, domain="id.tust.edu.cn", path="/"):
    """把外部会话注入进来（WebView 人工登录后的兜底路径）。

    为什么需要：滑块验证码、首次改密、企业微信确认这些只能人工完成，
    用户在 WebView 里登录成功后，App 用 CookieManager 读出 cookie 交给这里，
    之后抓课表/成绩就能复用同一个会话，不必再让用户输密码。

    cookies 可以是 JSON 数组 [{name,value,domain?,path?}]，
    也可以是浏览器里的 Cookie 请求头字符串 "k=v; k2=v2"。
    """
    _session()
    items = []
    if isinstance(cookies, str):
        text = cookies.strip()
        if text.startswith("["):
            try:
                items = json.loads(text)
            except Exception:
                items = []
        else:
            for part in text.split(";"):
                if "=" in part:
                    k, v = part.split("=", 1)
                    items.append({"name": k.strip(), "value": v.strip()})
    elif isinstance(cookies, (list, tuple)):
        items = list(cookies)

    added = 0
    for it in items:
        name = (it.get("name") or "").strip()
        if not name:
            continue
        dom = it.get("domain") or domain
        # CookieJar 要求 domain 以点开头表示「含子域」，这里按传入值原样使用
        cookie = http.cookiejar.Cookie(
            version=0, name=name, value=it.get("value") or "",
            port=None, port_specified=False,
            domain=dom, domain_specified=True, domain_initial_dot=dom.startswith("."),
            path=it.get("path") or path, path_specified=True,
            secure=bool(it.get("secure")), expires=None, discard=True,
            comment=None, comment_url=None, rest={}, rfc2109=False,
        )
        _jar.set_cookie(cookie)
        added += 1
    _save_cookies()
    return _ok(added=added)


def cookie_header(url):
    """给 OkHttp 用的 Cookie 请求头（Python 侧抓到的会话偶尔要交给 Kotlin 发请求）。"""
    _session()
    host = urllib.parse.urlparse(url).hostname or ""
    pairs = [c for c in _jar if host.endswith(c.domain.lstrip(".")) or c.domain.lstrip(".") in host]
    return "; ".join("%s=%s" % (c.name, c.value) for c in pairs)


def discard():
    """清掉本地会话（退出登录）。"""
    global _jar, _opener
    if _jar is not None:
        _jar.clear()
    _jar = None
    _opener = None
    if _cookie_path and os.path.exists(_cookie_path):
        try:
            os.remove(_cookie_path)
        except OSError:
            pass
    return _ok(message="已退出登录")
