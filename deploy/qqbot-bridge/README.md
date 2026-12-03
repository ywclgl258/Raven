# QQ Bot -> omp 桥接

这个目录提供一个最小桥接服务，把 QQ Bot 消息转成受限的 `omp -p` 请求：每条消息在专用
profile、每发送者独立状态目录下以 `--no-tools` 无工具模式运行，只产出文本回复。

## 1. 准备

1. 在 QQ 开放平台创建机器人，个人主体即可先做内测。
2. 记录 `AppID` 和 `AppSecret`。
3. 记录获准使用机器人的私聊 `user_openid`，以及群聊的 `group_openid` 和 `member_openid`。
4. 设置服务范围、隐私协议，添加内部体验号码。
5. 个人场景建议先用 WebSocket；公开服务再切 Webhook，并配置 IP 白名单。

## 2. 配置

```powershell
cd deploy\qqbot-bridge
copy .env.example .env
# 编辑 .env，填入 QQ_BOT_APP_ID、QQ_BOT_APP_SECRET 和两份白名单
```

`.env` 示例：

```env
QQ_BOT_APP_ID=replace-with-app-id
QQ_BOT_APP_SECRET=replace-with-app-secret
QQ_BOT_ALLOWED_USERS=openid-of-trusted-user
QQ_BOT_ALLOWED_GROUPS=openid-of-trusted-group
OMP_REPO_ROOT=D:/Raven
OMP_COMMAND=omp
OMP_TIMEOUT_SECONDS=300
OMP_MAX_COST_USD=2.00
OMP_EXTRA_ARGS=
```

## 3. 发件人与群聊授权

- `QQ_BOT_ALLOWED_USERS` 必填。私聊校验 `user_openid`，群聊校验 `member_openid`。
- `QQ_BOT_ALLOWED_GROUPS` 指定允许使用机器人的群 `group_openid`。群和发言者必须同时获准。

## 4. 安装依赖

```powershell
python -m pip install -U qq-botpy python-dotenv
```

## 5. 运行

```powershell
python bridge.py
```

每条消息在独立的发送者目录中启动 `omp -p`。模型可以根据消息内容给出文字回复。文件读写和命令执行均已禁用。

## 6. 进程隔离

每条消息的 `omp` 子进程运行在一个受限会话里：

- `--no-tools`（omp ≥ 19.2.0 起为完整受限模式）：不加载任何工具、MCP、LSP、扩展、
  自定义工具、记忆后端与 auto-learn；子代理继承同样的限制。
- `--no-context-files`：不读仓库的 `AGENTS.md`/`CLAUDE.md` 上下文文件。
- `--no-skills` / `--no-rules`：不加载技能与规则。
- `--no-session`：会话不留存；`--no-title`：不做标题生成。
- `--offline`：辅助功能（标题、记忆、后备模型、联网搜索等）只走当前模型所在
  provider。这不是网络防火墙，但在 `--no-tools` 下本就没有 MCP 或网页工具可走。
- `--max-time` / `--max-cost`：时间与花费双重上限，来自 `OMP_TIMEOUT_SECONDS` 与
  `OMP_MAX_COST_USD`；子进程整体超时由 Python 侧 `subprocess.run` 同时兜底。
- stdin 接 `DEVNULL`，QQ 消息只经 argv 进入提示词（位于 `--` 之后），不能被拼接成
  其他 CLI 输入。

## 7. 每发送者状态隔离

omp 的工作目录和配置目录位于 `QQ_BOT_STATE_ROOT`（默认 `~/.raven/qqbot-bridge`）下。私聊目录按
`user_openid`，群聊按 `group_openid + member_openid`。目录名包含原始标识的
SHA-256 摘要前缀，避免碰撞与路径注入；一个发送者无法读取另一个发送者的状态。
omp 仍使用 `OMP_PROFILE=qqbot-bridge` 命名 profile，进一步与主机日常配置分离。
因为 `--no-session` 不写会话文件，这些目录平时只承载轻量索引与缓存。

## 8. 凭据与环境隔离

子进程环境只包含固定透传列表（`PATH`、`PATHEXT`、`SYSTEMROOT`、`SYSTEMDRIVE`、
`WINDIR`、`COMSPEC`、`TEMP`/`TMP`/`TMPDIR`、`HOME`/`USERPROFILE`/`APPDATA`/
`LOCALAPPDATA`、`LANG`/`LC_ALL` 等运行必需变量）加上三个隔离变量
（`OMP_PROFILE`、`PI_CONFIG_DIR`、`PI_CODING_AGENT_DIR`）；
把模型 API 凭据配置为环境变量，在 `QQ_BOT_CHILD_ENV_EXTRA` 中填写对应变量名。桥接凭据留在父进程。子进程从独立目录启动，启动失败只返回简短提示。

`OMP_REPO_ROOT` 用于检查工作目录是否处于仓库之外。`OMP_EXTRA_ARGS` 支持 `--model`、`--provider` 和 `--thinking` 模型设置。Windows 支持原生 OMP 可执行文件，也可识别标准 npm 安装目录并用 Bun 直接启动其 CLI。

## 9. 离线测试
- 离线自检：`python -m unittest discover -s . -p "test_bridge.py" -v`
  （无需 QQ 凭据，不会连接 QQ）。
