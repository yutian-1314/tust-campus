# -*- coding: utf-8 -*-
"""纯标准库 AES（仅加密方向）+ CBC + PKCS7。

为什么自己实现
    Chaquopy 运行时只带标准库（见 app/build.gradle.kts 的 chaquopy 块：构建期不装
    任何第三方包），而天津科技大学统一身份认证要求把密码按 AES-128-CBC 加密后提交
    （算法来自 CAS 登录页的 encrypt.js：getAesString / encryptAES）。
    项目里已有同类先例：kingo_des.py 为金智教务实现了纯 Python DES。

只做加密
    登录只需要把明文密码加密成密文，不需要解密，省掉逆 S 盒与 InvMixColumns。
"""

import base64

__all__ = ["cbc_encrypt", "encrypt_b64", "pkcs7_pad", "self_test"]


def _build_sbox():
    """按 AES 定义在 GF(2^8) 上生成 S 盒，避免手抄 256 个常量抄错。"""
    sbox = [0] * 256
    p = q = 1
    while True:
        # p *= 3
        p = (p ^ ((p << 1) & 0xFF) ^ (0x1B if p & 0x80 else 0)) & 0xFF
        # q /= 3
        q ^= (q << 1) & 0xFF
        q ^= (q << 2) & 0xFF
        q ^= (q << 4) & 0xFF
        if q & 0x80:
            q ^= 0x09
        q &= 0xFF
        x = q ^ ((q << 1) | (q >> 7)) ^ ((q << 2) | (q >> 6)) \
              ^ ((q << 3) | (q >> 5)) ^ ((q << 4) | (q >> 4))
        sbox[p] = (x ^ 0x63) & 0xFF
        if p == 1:
            break
    sbox[0] = 0x63
    return sbox


_SBOX = _build_sbox()
_RCON = [0x01, 0x02, 0x04, 0x08, 0x10, 0x20, 0x40, 0x80, 0x1B, 0x36]


def _xtime(a):
    a <<= 1
    if a & 0x100:
        a = (a ^ 0x1B) & 0xFF
    return a & 0xFF


def _key_expansion(key):
    nk = len(key) // 4
    nr = nk + 6
    w = [list(key[4 * i:4 * i + 4]) for i in range(nk)]
    for i in range(nk, 4 * (nr + 1)):
        temp = list(w[i - 1])
        if i % nk == 0:
            temp = temp[1:] + temp[:1]
            temp = [_SBOX[b] for b in temp]
            temp[0] ^= _RCON[i // nk - 1]
        elif nk > 6 and i % nk == 4:
            temp = [_SBOX[b] for b in temp]
        w.append([w[i - nk][j] ^ temp[j] for j in range(4)])
    return w, nr


def _add_round_key(s, w, rnd):
    for c in range(4):
        col = w[rnd * 4 + c]
        for r in range(4):
            s[r][c] ^= col[r]


def _sub_bytes(s):
    for r in range(4):
        for c in range(4):
            s[r][c] = _SBOX[s[r][c]]


def _shift_rows(s):
    for r in range(1, 4):
        s[r] = s[r][r:] + s[r][:r]


def _mix_columns(s):
    for c in range(4):
        a0, a1, a2, a3 = s[0][c], s[1][c], s[2][c], s[3][c]
        t = a0 ^ a1 ^ a2 ^ a3
        s[0][c] = a0 ^ t ^ _xtime(a0 ^ a1)
        s[1][c] = a1 ^ t ^ _xtime(a1 ^ a2)
        s[2][c] = a2 ^ t ^ _xtime(a2 ^ a3)
        s[3][c] = a3 ^ t ^ _xtime(a3 ^ a0)


def _encrypt_block(block, w, nr):
    # AES 状态矩阵按列填充：state[r][c] = block[r + 4c]
    s = [[block[r + 4 * c] for c in range(4)] for r in range(4)]
    _add_round_key(s, w, 0)
    for rnd in range(1, nr):
        _sub_bytes(s)
        _shift_rows(s)
        _mix_columns(s)
        _add_round_key(s, w, rnd)
    _sub_bytes(s)
    _shift_rows(s)
    _add_round_key(s, w, nr)
    return bytes(s[r][c] for c in range(4) for r in range(4))


def pkcs7_pad(data):
    n = 16 - len(data) % 16
    return data + bytes([n]) * n


def cbc_encrypt(data, key, iv):
    """AES-CBC + PKCS7。key 需 16/24/32 字节，iv 需 16 字节。"""
    if len(key) not in (16, 24, 32):
        raise ValueError("AES key 长度必须是 16/24/32 字节，实际 %d" % len(key))
    if len(iv) != 16:
        raise ValueError("AES iv 长度必须是 16 字节，实际 %d" % len(iv))
    w, nr = _key_expansion(key)
    padded = pkcs7_pad(data)
    out = bytearray()
    prev = iv
    for i in range(0, len(padded), 16):
        blk = bytes(a ^ b for a, b in zip(padded[i:i + 16], prev))
        prev = _encrypt_block(blk, w, nr)
        out += prev
    return bytes(out)


def encrypt_b64(data, key, iv):
    return base64.b64encode(cbc_encrypt(data, key, iv)).decode("ascii")


def self_test():
    """用 NIST 公开测试向量自检，返回 True 表示实现正确。"""
    # FIPS-197 附录 B：单块（等价于 ECB）
    key = bytes.fromhex("000102030405060708090a0b0c0d0e0f")
    pt = bytes.fromhex("00112233445566778899aabbccddeeff")
    w, nr = _key_expansion(key)
    if _encrypt_block(pt, w, nr).hex() != "69c4e0d86a7b0430d8cdb78070b4c55a":
        return False
    # SP 800-38A F.2.1：CBC-AES128
    # ★ 该向量是「无填充」的整块，而 cbc_encrypt 会按 PKCS7 补一整块，
    #   所以只比对前 16 字节（首个密文块）。
    key = bytes.fromhex("2b7e151628aed2a6abf7158809cf4f3c")
    iv = bytes.fromhex("000102030405060708090a0b0c0d0e0f")
    pt = bytes.fromhex("6bc1bee22e409f96e93d7e117393172a")
    if cbc_encrypt(pt, key, iv)[:16].hex() != "7649abac8119b246cee98e9b12e9197d":
        return False
    # S 盒抽查（防止生成算法写错却碰巧过向量）
    return (_SBOX[0x00] == 0x63 and _SBOX[0x01] == 0x7C
            and _SBOX[0x53] == 0xED and _SBOX[0xFF] == 0x16)


if __name__ == "__main__":
    print("AES self_test:", "OK" if self_test() else "FAILED")
