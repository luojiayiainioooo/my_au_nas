#!/usr/bin/env python3
"""
MY AU NAS 本地受控 MCP 签名桥接器（纯 Python 3 标准库，零额外依赖）。

作用：
- 把桌面端 AI 客户端（Antigravity / Codex / 其他 MCP 客户端）的标准 stdio JSON-RPC 2.0 流量，
  安全转发至手机端 `POST /api/mcp` 端点；
- 在本机实时附加 `X-Hub-Token` 与 `X-Hub-Timestamp / X-Hub-Nonce / X-Hub-Signature`
  HMAC-SHA256 签名，绝不为了兼容外部客户端而降低手机网关的严格安全防线。

环境变量（严禁硬编码到脚本）：
- MYAUNAS_URL         必填，如 https://nas.example.com:29443 或 http://192.168.1.10:5245
- MYAUNAS_TOKEN       必填，Admin 或 Viewer Token
- MYAUNAS_HMAC_SECRET 走公网 TLS 严格模式时必填（与手机 nas.env 中 HUB_HMAC_SECRET 一致）
- MYAUNAS_CA_CERT     可选，自签证书 PEM 路径（严禁跳过 TLS 校验）
"""

import hashlib
import hmac
import json
import os
import secrets
import ssl
import sys
import time
import ipaddress
import urllib.error
import urllib.parse
import urllib.request


def is_private_or_loopback(hostname: str) -> bool:
    h = hostname.strip().strip("[]").lower()
    if h == "localhost":
        return True
    try:
        ip = ipaddress.ip_address(h)
        return ip.is_loopback or ip.is_private or ip.is_link_local
    except ValueError:
        return False


def validate_base_url(base_url: str) -> None:
    parsed = urllib.parse.urlparse(base_url)
    if parsed.scheme not in ("http", "https") or not parsed.hostname:
        raise ValueError("MYAUNAS_URL 必须为合法 http:// 或 https:// 地址")
    if parsed.scheme == "http" and not is_private_or_loopback(parsed.hostname):
        raise ValueError("公网地址禁止明文 HTTP 发送凭据，请改用 https://")


def build_ssl_context() -> ssl.SSLContext:
    ca_path = os.environ.get("MYAUNAS_CA_CERT", "").strip()
    if ca_path:
        return ssl.create_default_context(cafile=ca_path)
    return ssl.create_default_context()


def sign_headers(method: str, path: str, body: bytes, token: str, hmac_secret: str) -> dict:
    headers = {
        "Content-Type": "application/json",
        "X-Hub-Token": token,
    }
    if hmac_secret:
        ts = str(int(time.time()))
        nonce = secrets.token_hex(12)
        body_hash = hashlib.sha256(body).hexdigest()
        payload = f"{method}|{path}|{ts}|{nonce}|{body_hash}".encode("utf-8")
        sig = hmac.new(hmac_secret.encode("utf-8"), payload, hashlib.sha256).hexdigest()
        # 严格对齐服务端 auth.rs:168 读取的请求头名
        headers["X-Timestamp"] = ts
        headers["X-Nonce"] = nonce
        headers["X-Signature"] = sig
        headers["X-Content-SHA256"] = body_hash
    return headers


def forward_one(base_url: str, token: str, hmac_secret: str, ctx: ssl.SSLContext, line: str) -> str | None:
    body = line.encode("utf-8")
    path = "/api/mcp"
    url = base_url.rstrip("/") + path
    req = urllib.request.Request(
        url=url,
        data=body,
        headers=sign_headers("POST", path, body, token, hmac_secret),
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=15, context=ctx) as resp:
            if resp.status == 202:
                return None
            return resp.read().decode("utf-8", errors="replace").strip()
    except urllib.error.HTTPError as e:
        err_body = e.read().decode("utf-8", errors="replace")[:300]
        return json.dumps({
            "jsonrpc": "2.0",
            "id": None,
            "error": {"code": -32000, "message": f"HTTP {e.code}: {err_body}"},
        }, ensure_ascii=False)
    except Exception as e:
        return json.dumps({
            "jsonrpc": "2.0",
            "id": None,
            "error": {"code": -32000, "message": f"桥接连接失败: {e}"},
        }, ensure_ascii=False)


def main() -> int:
    base_url = os.environ.get("MYAUNAS_URL", "").strip()
    token = os.environ.get("MYAUNAS_TOKEN", "").strip()
    hmac_secret = os.environ.get("MYAUNAS_HMAC_SECRET", "").strip()
    if not base_url or not token:
        sys.stderr.write("缺少必填环境变量 MYAUNAS_URL 或 MYAUNAS_TOKEN\n")
        return 2
    try:
        validate_base_url(base_url)
    except ValueError as e:
        sys.stderr.write(f"安全校验拒绝启动：{e}\n")
        return 2

    ctx = build_ssl_context()
    for raw in sys.stdin:
        line = raw.strip()
        if not line:
            continue
        reply = forward_one(base_url, token, hmac_secret, ctx, line)
        if reply:
            sys.stdout.write(reply + "\n")
            sys.stdout.flush()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
