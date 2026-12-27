#!/data/data/com.termux/files/usr/bin/bash
# 免 Root 入口：复用同版本完整安装器，避免两套初始化、鉴权和自检逻辑逐渐分叉。
# 仓库 luojiayiainioooo/my_au_nas；精确匹配 my_au_nas-hub-server-aarch64-${TAG}。
# OpenList 仅从 .tar.gz 提取指定文件并 chmod 700；不向局域网暴露 5244。
# ~/nas-service/nas.env 和 openlist-data 分别保留，仅 --reset 可重置。
# NAS 根 /storage/emulated/0/NAS；Hub 5245 / TLS 29443；Cloudflare 使用 DDNS_ZONE_ID。
# 与看门狗统一：OPENLIST_LOCAL_ONLY=1、GOGC=30、GOMEMLIMIT=24MiB、SSL_CERT_FILE。
# bash install-noroot.sh [--reset] [--show-secrets]；默认仅展示脱敏客户端 JSON。
set +x
set -eu
umask 077
for arg in "$@"; do
    case "$arg" in
        --reset|--show-secrets|--help) ;;
        *) echo "免 Root 模式不接受该参数" >&2; exit 2 ;;
    esac
done

# 本地检出时优先使用相邻脚本。管道安装时先完整下载再解析，避免网络中断执行半份脚本。
if [[ -n ${BASH_SOURCE[0]:-} ]]; then
    installer="$(dirname -- "${BASH_SOURCE[0]}")/auto-setup-android.sh"
    if [[ -f $installer && ! -L $installer ]]; then
        exec bash "$installer" --no-root "$@"
    fi
fi
repo=luojiayiainioooo/my_au_nas
body=$(curl -q --proto '=https' --proto-redir '=https' -fsSL --max-time 90 \
    "https://raw.githubusercontent.com/$repo/main/server/auto-setup-android.sh")
[[ $body == *'main "$@"'* ]] || { echo "下载的安装器不完整" >&2; exit 1; }
bash -n -c "$body"
exec bash -c "$body" install-noroot --no-root "$@"
