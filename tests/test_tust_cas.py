#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""tust_cas / aes_cbc 离线单元测试（不联网、不碰真实账号）。

运行：python tests/test_tust_cas.py
"""

import base64
import json
import os
import sys

sys.path.insert(0, os.path.abspath("app/src/main/python"))

import aes_cbc  # noqa: E402
import tust_cas  # noqa: E402

# 登录页骨架：字段名与真实页面一致（真实页面见 id.tust.edu.cn/authserver/login）
LOGIN_PAGE = """
<html><head><title>统一身份认证平台</title></head><body>
<script>var captchaSwitch = "2";</script>
<form class="loginFromClass" method="post" id="pwdFromId" action="/authserver/login">
  <input id="username" name="username" type="text" value="">
  <input id="password" name="passwordText" type="password" maxlength="32">
  <input id="saltPassword" name="password" type="hidden">
  <input type="text" id="captcha" name="captcha">
  <input type="hidden" id="_eventId" name="_eventId" value="submit" />
  <input type="hidden" id="cllt" name="cllt" value="userNameLogin">
  <input type="hidden" id="dllt" name="dllt" value="generalLogin">
  <input type="hidden" name="lt" id="lt" value="" />
  <input type="hidden" id="pwdEncryptSalt" value="K1qBNvuasgcfwQoo" />
  <input type="hidden" id="execution" name="execution" value="e1s1" />
</form>
<span id="showErrorTip"></span>
</body></html>
"""

ERROR_PAGE = LOGIN_PAGE.replace(
    '<span id="showErrorTip"></span>',
    '<span id="showErrorTip" class="form-error">用户名或密码错误</span>',
)

PWD_CHANGE_URL = "https://id.tust.edu.cn/authserver/modifyPwd/index"


class FakeNet:
    """按调用顺序返回预设响应，并模拟跳转链记录。"""

    def __init__(self, responses):
        self.responses = list(responses)
        self.calls = []
        # 记录每次调用是否要求「不跟随站外跳转」，换票那一步应该为 True
        self.offsite = []

    def __call__(self, url, data=None, referer=None, timeout=20, offsite_stop=False):
        self.calls.append((url, data))
        self.offsite.append(offsite_stop)
        del tust_cas._last_chain[:]
        status, final, body, chain = self.responses.pop(0)
        for item in chain:
            tust_cas._last_chain.append(item)
        return status, final, body.encode("utf-8")


def _install(fake):
    tust_cas._request = fake
    tust_cas._session = lambda: None  # 测试里不建真实连接
    tust_cas._mfa_url = ""            # 多因子页地址是模块状态，用例之间要清干净
    return fake


def test_aes_vectors():
    assert aes_cbc.self_test(), "AES 未通过 NIST 向量自检"


def test_encrypt_password_structure():
    enc = tust_cas.encrypt_password("TestPass123", "K1qBNvuasgcfwQoo")
    raw = base64.b64decode(enc)
    # 明文 = 64 字节随机前缀 + 密码；AES 块长 16，PKCS7 补齐
    plain_len = 64 + len("TestPass123".encode("utf-8"))
    expect = (plain_len // 16 + 1) * 16
    assert len(raw) == expect, "密文长度应为 %d，实际 %d" % (expect, len(raw))
    assert len(raw) % 16 == 0

    # 同一个密码两次加密结果必须不同（随机前缀 + 随机 IV）
    assert tust_cas.encrypt_password("TestPass123", "K1qBNvuasgcfwQoo") != enc

    # salt 为空时按 encrypt.js 的行为原样返回明文
    assert tust_cas.encrypt_password("TestPass123", "") == "TestPass123"

    # 盐长度非法要报错，而不是悄悄发出错误密文
    try:
        tust_cas.encrypt_password("x", "short")
        raise AssertionError("盐长度非法时应当抛异常")
    except ValueError:
        pass


def test_parse_login_page():
    page = tust_cas.parse_login_page(LOGIN_PAGE)
    assert page["salt"] == "K1qBNvuasgcfwQoo", page
    assert page["execution"] == "e1s1"
    assert page["lt"] == ""
    assert page["captcha_switch"] == "2"
    assert page["action"] == "/authserver/login"


def test_login_fields():
    page = tust_cas.parse_login_page(LOGIN_PAGE)
    fields = tust_cas._login_fields("20230001", "CIPHER", page)
    assert fields["username"] == "20230001"
    assert fields["password"] == "CIPHER"
    assert fields["cllt"] == "userNameLogin"
    assert fields["dllt"] == "generalLogin"
    assert fields["_eventId"] == "submit"
    assert fields["execution"] == "e1s1"
    # 明文密码框 passwordText 不能出现在提交字段里
    assert "passwordText" not in fields


def test_login_success_with_ticket():
    _install(FakeNet([
        (200, tust_cas.LOGIN_URL, LOGIN_PAGE, []),
        (200, tust_cas.CHECK_CAPTCHA_URL, json.dumps({"isNeed": False, "isNeedActive": False}), []),
        (302, tust_cas.LOGIN_URL, "", [
            (tust_cas.LOGIN_URL, 302, "https://jwxtxs.tust.edu.cn/?ticket=ST-123-abc"),
        ]),
    ]))
    res = json.loads(tust_cas.login("20230001", "pw", service="https://jwxtxs.tust.edu.cn/"))
    assert res["ok"] is True, res
    assert res["status"] == "success"
    assert res["ticket"] == "ST-123-abc"
    assert "ticket=" in res["redirect"]


def test_login_need_slider_captcha():
    _install(FakeNet([
        (200, tust_cas.LOGIN_URL, LOGIN_PAGE, []),
        (200, tust_cas.CHECK_CAPTCHA_URL, json.dumps({"isNeed": True, "isNeedActive": False}), []),
    ]))
    res = json.loads(tust_cas.login("20230001", "pw"))
    assert res["ok"] is False, res
    assert res["status"] == "need_captcha"
    assert res["slider_url"] == tust_cas.SLIDER_CAPTCHA_URL


def test_login_need_active():
    _install(FakeNet([
        (200, tust_cas.LOGIN_URL, LOGIN_PAGE, []),
        (200, tust_cas.CHECK_CAPTCHA_URL, json.dumps({"isNeed": False, "isNeedActive": True}), []),
    ]))
    res = json.loads(tust_cas.login("20230001", "pw"))
    assert res["status"] == "need_active", res


def test_login_bad_credentials():
    _install(FakeNet([
        (200, tust_cas.LOGIN_URL, LOGIN_PAGE, []),
        (200, tust_cas.CHECK_CAPTCHA_URL, json.dumps({"isNeed": False}), []),
        (200, tust_cas.LOGIN_URL, ERROR_PAGE, []),
    ]))
    res = json.loads(tust_cas.login("20230001", "wrong"))
    assert res["ok"] is False, res
    assert res["status"] == "bad_credentials"
    assert "密码" in res["message"]


def test_login_need_password_change():
    _install(FakeNet([
        (200, tust_cas.LOGIN_URL, LOGIN_PAGE, []),
        (200, tust_cas.CHECK_CAPTCHA_URL, json.dumps({"isNeed": False}), []),
        (302, PWD_CHANGE_URL, "", [(tust_cas.LOGIN_URL, 302, PWD_CHANGE_URL)]),
    ]))
    res = json.loads(tust_cas.login("20230001", "pw"))
    assert res["status"] == "need_password_change", res


def test_login_already_logged_in():
    _install(FakeNet([
        (302, "https://jwxtxs.tust.edu.cn/", "", [
            (tust_cas.LOGIN_URL, 302, "https://jwxtxs.tust.edu.cn/?ticket=ST-x"),
        ]),
    ]))
    res = json.loads(tust_cas.login("20230001", "pw"))
    assert res["ok"] is True and res["status"] == "already_logged_in", res


def test_no_login_page_is_error():
    _install(FakeNet([(403, tust_cas.LOGIN_URL, "<html>403 禁止访问</html>", [])]))
    res = json.loads(tust_cas.login("20230001", "pw"))
    assert res["ok"] is False and res["status"] == "no_login_page", res


# ── 多因子认证 ──────────────────────────────────────────────

# 页面注入的 reAuthParams：故意在字符串值里放花括号和转义引号，
# 用来验证 parse_reauth_page 的括号配对不会被字符串内容骗到。
MFA_PAGE = """
<html><head><script>
var contextPath = "https://id.tust.edu.cn/authserver";
var reAuthParams = { "reAuthType":"3", "isMultifactor":"true", "isSleepAccount": "0",
  "service":null, "reAuthUserId":"20260001", "pwdEncryptSalt":"nh5pvHrA45DAyA4V",
  "trustDeviceAskLine":"是否信任此登录设备？{仅本次登录}", "optionalValidTip":null };
</script></head><body></body></html>
"""

# 登录后落到的普通页面：既没有登录表单，也没有多因子参数
LANDING_PAGE = "<html><head><title>统一身份认证平台</title></head><body>ok</body></html>"


def test_parse_reauth_page():
    p = tust_cas.parse_reauth_page(MFA_PAGE)
    assert p["reAuthType"] == "3", p
    assert p["reAuthUserId"] == "20260001"
    assert p["isSleepAccount"] == "0"
    assert p["service"] is None
    # 字符串里的花括号不能把 JSON 提前截断
    assert "{" in p["trustDeviceAskLine"], p["trustDeviceAskLine"]


def test_parse_reauth_page_missing():
    assert tust_cas.parse_reauth_page("<html>没有参数</html>") == {}


def test_mfa_state():
    _install(FakeNet([(200, tust_cas.MFA_VIEW_URL, MFA_PAGE, [])]))
    st = json.loads(tust_cas.mfa_state())
    assert st["ok"] is True, st
    assert st["re_auth_type"] == "3"
    assert st["type_name"] == "短信验证码"
    assert st["trust_supported"] is True
    assert st["user_id"] == "20260001"


def test_mfa_send_code_uses_sms_channel():
    fake = _install(FakeNet([
        (200, tust_cas.MFA_VIEW_URL, MFA_PAGE, []),
        (200, tust_cas.MFA_SEND_CODE_URL,
         json.dumps({"res": "success", "returnMessage": "验证码已发送",
                     "mobile": "152****9369", "codeTime": 120}), []),
    ]))
    r = json.loads(tust_cas.mfa_send_code("sms"))
    assert r["ok"] is True and r["code_time"] == 120, r
    url, data = fake.calls[-1]
    assert url == tust_cas.MFA_SEND_CODE_URL
    assert data["authCodeTypeName"] == "reAuthDynamicCodeType", data
    assert data["userName"] == "20260001"


def test_mfa_send_code_rejects_other_channel():
    """页面当前是短信时，不该偷偷按邮箱去发。"""
    _install(FakeNet([(200, tust_cas.MFA_VIEW_URL, MFA_PAGE, [])]))
    r = json.loads(tust_cas.mfa_send_code("email"))
    assert r["ok"] is False and r["status"] == "type_mismatch", r


def test_mfa_submit_success():
    fake = _install(FakeNet([
        (200, tust_cas.MFA_VIEW_URL, MFA_PAGE, []),
        (200, tust_cas.MFA_SUBMIT_URL, json.dumps({}), []),
        (302, "https://jwxtxs.tust.edu.cn/", LANDING_PAGE, [
            (tust_cas.LOGIN_URL, 302, "https://jwxtxs.tust.edu.cn/?ticket=ST-mfa-1"),
        ]),
    ]))
    r = json.loads(tust_cas.mfa_submit("123456", trust=True))
    assert r["ok"] is True and r["status"] == "success", r
    assert r["ticket"] == "ST-mfa-1"
    # 信任设备要体现在提交参数里
    url, data = fake.calls[1]
    assert data["skipTmpReAuth"] == "true", data
    assert data["dynamicCode"] == "123456"
    assert data["reAuthType"] == "3"
    # 换票那一步不能追进站外目标系统（教务校外会被拦成 403）
    assert fake.offsite[2] is True, fake.offsite


def test_mfa_submit_not_trusted():
    fake = _install(FakeNet([
        (200, tust_cas.MFA_VIEW_URL, MFA_PAGE, []),
        (200, tust_cas.MFA_SUBMIT_URL, json.dumps({}), []),
        (200, tust_cas.LOGIN_URL, LANDING_PAGE, []),
    ]))
    json.loads(tust_cas.mfa_submit("123456", trust=False))
    assert fake.calls[1][1]["skipTmpReAuth"] == "false"


def test_mfa_submit_wrong_code():
    _install(FakeNet([
        (200, tust_cas.MFA_VIEW_URL, MFA_PAGE, []),
        (200, tust_cas.MFA_SUBMIT_URL,
         json.dumps({"code": "reAuth_failed", "msg": "验证码错误"}), []),
    ]))
    r = json.loads(tust_cas.mfa_submit("000000"))
    assert r["ok"] is False and r["status"] == "mfa_failed", r
    assert "验证码" in r["message"]
    # 服务端原话要带出来，便于排查
    assert r["raw"]["code"] == "reAuth_failed"


def test_mfa_submit_unexpected_code_is_not_success():
    """没见过的返回码不能当成通过，否则会把半成品会话当成功。"""
    _install(FakeNet([
        (200, tust_cas.MFA_VIEW_URL, MFA_PAGE, []),
        (200, tust_cas.MFA_SUBMIT_URL, json.dumps({"code": "reAuth_whatever"}), []),
    ]))
    r = json.loads(tust_cas.mfa_submit("123456"))
    assert r["ok"] is False and r["status"] == "mfa_unexpected", r


def test_mfa_submit_still_needs_mfa():
    _install(FakeNet([
        (200, tust_cas.MFA_VIEW_URL, MFA_PAGE, []),
        (200, tust_cas.MFA_SUBMIT_URL, json.dumps({}), []),
        (200, tust_cas.MFA_VIEW_URL, MFA_PAGE, []),
    ]))
    r = json.loads(tust_cas.mfa_submit("123456"))
    assert r["ok"] is False and r["status"] == "need_mfa", r


def test_mfa_notice():
    fake = _install(FakeNet([
        (200, tust_cas.MFA_VIEW_URL, MFA_PAGE, []),
        (200, tust_cas.MFA_SUBMIT_URL, json.dumps({}), []),
        (302, "https://jwxtxs.tust.edu.cn/", LANDING_PAGE, [
            (tust_cas.LOGIN_URL, 302, "https://jwxtxs.tust.edu.cn/?ticket=ST-notice-1"),
        ]),
    ]))
    r = json.loads(tust_cas.mfa_notice(trust=True))
    assert r["ok"] is True and r["ticket"] == "ST-notice-1", r
    assert fake.calls[1][1]["reAuthType"] == "19"


def test_session_state_login_required():
    _install(FakeNet([(200, tust_cas.LOGIN_URL, LOGIN_PAGE, [])]))
    assert json.loads(tust_cas.session_state())["state"] == "login_required"


def test_session_state_need_mfa():
    _install(FakeNet([(200, tust_cas.MFA_VIEW_URL, MFA_PAGE, [])]))
    st = json.loads(tust_cas.session_state())
    assert st["state"] == "need_mfa" and st["re_auth_type"] == "3"


def test_session_state_ok_with_ticket():
    # session_alive() 内部还会再查一次，所以要备两份响应
    _install(FakeNet([
        (302, "https://jwxtxs.tust.edu.cn/", LANDING_PAGE, [
            (tust_cas.LOGIN_URL, 302, "https://jwxtxs.tust.edu.cn/?ticket=ST-ok"),
        ]),
        (302, "https://jwxtxs.tust.edu.cn/", LANDING_PAGE, [
            (tust_cas.LOGIN_URL, 302, "https://jwxtxs.tust.edu.cn/?ticket=ST-ok"),
        ]),
    ]))
    st = json.loads(tust_cas.session_state())
    assert st["state"] == "ok" and st["ticket"] == "ST-ok", st
    assert tust_cas.session_alive() is True


def test_login_reports_need_mfa():
    """密码通过但被要求二次验证时，login() 必须如实上报，而不是当成未知错误。"""
    _install(FakeNet([
        (200, tust_cas.LOGIN_URL, LOGIN_PAGE, []),
        (200, tust_cas.CHECK_CAPTCHA_URL, json.dumps({"isNeed": False}), []),
        (200, tust_cas.MFA_VIEW_URL, MFA_PAGE, []),
    ]))
    r = json.loads(tust_cas.login("20260001", "pw"))
    assert r["ok"] is False and r["status"] == "need_mfa", r
    assert r["re_auth_type"] == "3"
    assert r["type_name"] == "短信验证码"
    assert r["trust_supported"] is True


TESTS = [v for k, v in sorted(globals().items()) if k.startswith("test_")]


def main():
    failed = 0
    for fn in TESTS:
        try:
            fn()
            print("  OK    %s" % fn.__name__)
        except AssertionError as e:
            failed += 1
            print("  FAIL  %s -> %s" % (fn.__name__, e))
        except Exception as e:  # noqa: BLE001
            failed += 1
            print("  ERROR %s -> %r" % (fn.__name__, e))
    print("\n%d 个用例，%d 个失败" % (len(TESTS), failed))
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
