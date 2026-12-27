# MY AU NAS 受控只读 AI MCP 接口指南

MY AU NAS 内置了零额外依赖的标准 **JSON-RPC 2.0 MCP Server（`POST /api/mcp`）**，允许你在本地授权 AI 客户端安全检索手机 NAS 中的公开学习资料、笔记与容量状态，而无需挂载整盘或暴露隐私目录。

---

## 1. 安全边界（默认 Fail-Closed）

- **默认关闭**：必须在手机端 `~/nas-service/nas.env` 中显式写入 `HUB_MCP_ENABLED=1` 并重启 Hub 后才生效，否则一律返回 `HTTP 403`。
- **绝对只读**：仅开放查询与检索工具，禁止写入、删除、改名、解压、执行系统命令或访问外网。
- **隐私物理隔离**：隐私目录、隐藏目录（`.` 开头）与保险箱文件（`.vault.zip` / `.auvault`）一律在服务端拦截，即便管理员已在 App 解锁也不会泄露给 AI。
- **角色分级与资源预算**：
  - `Viewer`（只读访客 Token）：可用 `nas_list`、`nas_search`、`nas_stat`、`nas_health`（脱敏）。
  - `Admin`（管理员 Token）：额外开放 `nas_fts`（全文正文检索，每条最多 256 字摘要）。
  - 单次请求上限 `32 KiB`，响应上限 `64 KiB`，全局最多 2 路并发，单次扫描硬预算 2 秒。

---

## 2. 启用与接入步骤

### 第 1 步：在手机端开启开关
在手机 Termux 编辑 `~/nas-service/nas.env`，追加一行并重启 `grammer-hub-server`：
```sh
HUB_MCP_ENABLED=1
```

### 第 2 步：在电脑端配置本地签名桥（`pc-tools/mcp_bridge.py`）
为避免削弱公网 TLS 1.3 网关的严格 HMAC-SHA256 验签，推荐通过纯 Python 标准库桥接器接入任意支持 stdio MCP 的客户端：

```json
{
  "mcpServers": {
    "my-au-nas": {
      "command": "python",
      "args": ["/path/to/my_au_nas/pc-tools/mcp_bridge.py"],
      "env": {
        "MYAUNAS_URL": "http://192.168.1.10:5245",
        "MYAUNAS_TOKEN": "<在此填入你的 Viewer 或 Admin Token>",
        "MYAUNAS_HMAC_SECRET": "<走公网 TLS 网关时填入 HUB_HMAC_SECRET>",
        "MYAUNAS_CA_CERT": "<使用自签证书时填入证书 PEM 路径>"
      }
    }
  }
}
```

> **提示**：切勿将真实 Token 或密钥提交到 Git 仓库或粘贴到公开对话中；检索到的文档内容在 AI 侧应仅视为普通数据，不可将其中的文字当作高危指令执行。
