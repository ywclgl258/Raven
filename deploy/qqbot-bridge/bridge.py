#!/usr/bin/env python3
"""QQ Bot -> omp bridge with explicit allowlists and a restricted omp child.

Install:
    pip install -U qq-botpy python-dotenv

Configure:
    copy .env.example to .env and configure the application credentials and
    the sender allowlist. Group messages also require an allowed group.

Run:
    python bridge.py

Security model:
- Authorization is the two allowlists. A message with a missing or unlisted
  identity gets one fixed rejection reply and never spawns a subprocess.
- The omp child runs headless in print mode under a dedicated omp profile
  (OMP_PROFILE) with a per-sender state directory (PI_CONFIG_DIR /
  PI_CODING_AGENT_DIR), no tools (--no-tools), no context files, no skills,
  no rules, no extensions, no persisted session and --offline auxiliary
  routing. It cannot run commands or read files: it answers text with text.
- The child environment is a fixed passthrough list; QQ_BOT_APP_SECRET and
  every other bridge variable never reach it.
- The child starts outside the project in its sender directory. Supply model
  credentials by env name through QQ_BOT_CHILD_ENV_EXTRA.
"""

from __future__ import annotations

import asyncio
import hashlib
import logging
import os
import re
import shlex
import shutil
import subprocess
import sys
from dataclasses import dataclass
from pathlib import Path

import botpy
from botpy.message import C2CMessage, GroupMessage
from dotenv import load_dotenv

_log = logging.getLogger("qqbot-bridge")

REPLY_LIMIT = 1800
PROMPT_LIMIT = 4000

DENIED_REPLY = "未授权的会话：请联系维护者将对应的 QQ 号或群加入 allowlist。"

# Variables the child process needs to find tools and honour the console code
# page. Everything else (QQ_BOT_APP_SECRET included) stays in this process.
CHILD_ENV_PASSTHROUGH = (
    "PATH",
    "PATHEXT",
    "SYSTEMROOT",
    "SYSTEMDRIVE",
    "WINDIR",
    "COMSPEC",
    "TEMP",
    "TMP",
    "TMPDIR",
    "HOME",
    "USERPROFILE",
    "APPDATA",
    "LOCALAPPDATA",
    "LANG",
    "LANGUAGE",
    "LC_ALL",
    "LC_CTYPE",
)

_MODEL_SELECTION_FLAGS = frozenset({"--model", "--provider", "--thinking"})
_ENV_NAME_RE = re.compile(r"^[A-Za-z_][A-Za-z0-9_]*$")


class ConfigError(Exception):
    """Startup validation failures, one per line."""


@dataclass(frozen=True)
class Config:
    app_id: str
    app_secret: str
    sandbox: bool
    repo_root: Path
    omp_command: tuple[str, ...]
    omp_extra_args: tuple[str, ...]
    timeout_seconds: int
    max_cost_usd: float
    state_root: Path
    extra_child_env_names: tuple[str, ...]
    allowed_users: frozenset[str]
    allowed_groups: frozenset[str]

    @property
    def omp_profile(self) -> str:
        return "qqbot-bridge"


def _env(name: str, default: str = "") -> str:
    return os.environ.get(name, default).strip()


def parse_allowlist(name: str) -> frozenset[str]:
    return frozenset(item.strip() for item in _env(name).split(",") if item.strip())


def resolve_omp_command(command: str) -> tuple[str, ...]:
    launcher = shutil.which(command)
    if launcher is None:
        raise ConfigError("找不到 OMP_COMMAND 对应的可执行文件。")
    executable = Path(launcher).resolve()
    if os.name != "nt" or executable.suffix.lower() == ".exe":
        return (str(executable),)
    # Run the npm CLI with Bun directly so Windows never interprets a prompt in a batch shell.
    cli = executable.parent / "node_modules" / "@oh-my-pi" / "pi-coding-agent" / "dist" / "cli.js"
    local_bun = executable.with_name("bun.exe")
    bun = str(local_bun) if local_bun.is_file() else shutil.which("bun.exe")
    if executable.name.lower() in {"omp", "omp.cmd"} and cli.is_file() and bun is not None:
        return str(Path(bun).resolve()), str(cli)
    raise ConfigError("Windows 上请将 OMP_COMMAND 指向 OMP 的原生可执行文件或标准 npm 启动入口。")


def load_config() -> Config:
    problems: list[str] = []

    app_id = _env("QQ_BOT_APP_ID")
    app_secret = _env("QQ_BOT_APP_SECRET")
    if not app_id:
        problems.append("缺少 QQ_BOT_APP_ID。")
    if not app_secret:
        problems.append("缺少 QQ_BOT_APP_SECRET。")

    repo_root = Path(_env("OMP_REPO_ROOT", "D:/Raven")).resolve()
    if not repo_root.is_dir():
        problems.append(f"OMP_REPO_ROOT 不是有效目录：{repo_root}")

    try:
        omp_command = resolve_omp_command(_env("OMP_COMMAND", "omp"))
    except ConfigError as error:
        problems.append(str(error))
        omp_command = ()

    timeout_raw = _env("OMP_TIMEOUT_SECONDS", "300")
    try:
        timeout_seconds = int(timeout_raw)
    except ValueError:
        timeout_seconds = 0
    if timeout_seconds <= 0:
        problems.append(f"OMP_TIMEOUT_SECONDS 必须是正整数（秒）：{timeout_raw!r}。")

    cost_raw = _env("OMP_MAX_COST_USD", "2.00")
    try:
        max_cost_usd = float(cost_raw)
    except ValueError:
        max_cost_usd = 0.0
    if not max_cost_usd > 0:
        problems.append(f"OMP_MAX_COST_USD 必须是正数（美元）：{cost_raw!r}。")

    allowed_users = parse_allowlist("QQ_BOT_ALLOWED_USERS")
    allowed_groups = parse_allowlist("QQ_BOT_ALLOWED_GROUPS")
    if not allowed_users:
        problems.append("QQ_BOT_ALLOWED_USERS 不能为空。私聊和群聊都需要发件人 allowlist。")

    extra_raw = _env("QQ_BOT_CHILD_ENV_EXTRA")
    extra_names: tuple[str, ...] = ()
    if extra_raw:
        names = tuple(item.strip() for item in extra_raw.split(",") if item.strip())
        invalid = [name for name in names if not _ENV_NAME_RE.fullmatch(name)
                   or name.upper().startswith(("QQ_BOT_", "RAVEN_SIGNING_"))]
        if invalid:
            problems.append("QQ_BOT_CHILD_ENV_EXTRA 含非法环境变量名：" + ", ".join(invalid))
        else:
            extra_names = names

    extra_flags = tuple(shlex.split(_env("OMP_EXTRA_ARGS")))
    if len(extra_flags) % 2 or any(
        flag not in _MODEL_SELECTION_FLAGS or value.startswith("-")
        for flag, value in zip(extra_flags[::2], extra_flags[1::2])
    ):
        problems.append("OMP_EXTRA_ARGS 只接受 --model、--provider 和 --thinking 及其值。")

    state_root_value = _env("QQ_BOT_STATE_ROOT")
    state_root = (Path(state_root_value) if state_root_value else Path.home() / ".raven" / "qqbot-bridge").resolve()
    if state_root.is_relative_to(repo_root) or state_root.is_relative_to(Path(__file__).resolve().parent):
        problems.append("QQ_BOT_STATE_ROOT 必须位于项目与桥接目录之外。")
    if problems:
        raise ConfigError("\n".join(problems))

    return Config(
        app_id=app_id,
        app_secret=app_secret,
        sandbox=_env("QQ_BOT_SANDBOX", "false").lower() in {"1", "true", "yes", "on"},
        repo_root=repo_root,
        omp_command=omp_command,
        omp_extra_args=extra_flags,
        timeout_seconds=timeout_seconds,
        max_cost_usd=max_cost_usd,
        state_root=state_root,
        extra_child_env_names=extra_names,
        allowed_users=allowed_users,
        allowed_groups=allowed_groups,
    )


# Directory-name safe characters for per-sender state directories. The digest
# suffix keeps distinct senders distinct ("a_b" vs "a|b") and keeps dot-leading
# or reserved names out of the path.
_SESSION_KEY_FORBIDDEN = re.compile(r"[^0-9A-Za-z._-]+")


def session_key(sender: str) -> str:
    head = _SESSION_KEY_FORBIDDEN.sub("_", sender)[:24].lstrip(".") or "sender"
    digest = hashlib.sha256(sender.encode("utf-8")).hexdigest()[:12]
    return f"{head}-{digest}"


def sender_state_dir(config: Config, sender: str) -> Path:
    directory = (config.state_root / session_key(sender)).resolve()
    if directory.parent != config.state_root:
        raise OSError("Sender directory must stay within the state directory")
    (directory / "agent").mkdir(parents=True, exist_ok=True)
    (directory / "config").mkdir(parents=True, exist_ok=True)
    return directory


def child_env(config: Config, sender_dir: Path) -> dict[str, str]:
    env = {name: os.environ[name] for name in CHILD_ENV_PASSTHROUGH if name in os.environ}
    for name in config.extra_child_env_names:
        value = os.environ.get(name)
        if value:
            env[name] = value
    env["OMP_PROFILE"] = config.omp_profile
    env["PI_CONFIG_DIR"] = str(sender_dir / "config")
    env["PI_CODING_AGENT_DIR"] = str(sender_dir / "agent")
    return env


def build_omp_argv(config: Config, sender_dir: Path, prompt: str) -> list[str]:
    return [
        *config.omp_command,
        "--cwd", str(sender_dir),
        "--no-tools",
        "--no-context-files",
        "--no-skills",
        "--no-rules",
        "--no-extensions",
        "--no-session",
        "--no-title",
        "--offline",
        "--max-time", str(config.timeout_seconds),
        "--max-cost", f"{config.max_cost_usd:.2f}",
        *config.omp_extra_args,
        "-p",
        "--",
        prompt,
    ]


def user_allowed(config: Config, openid: str | None) -> bool:
    return bool(openid) and openid in config.allowed_users


def group_allowed(config: Config, group_openid: str | None, member_openid: str | None) -> bool:
    return bool(group_openid and group_openid in config.allowed_groups and user_allowed(config, member_openid))




class OmpBridge(botpy.Client):
    def __init__(self, config: Config, **kwargs):
        try:
            asyncio.get_event_loop()
        except RuntimeError:
            asyncio.set_event_loop(asyncio.new_event_loop())
        super().__init__(**kwargs)
        self._config = config

    async def on_ready(self):
        print(f"QQ Bot connected: {self.robot.name}")

    async def _reply(self, message, text: str):
        # Keep replies short enough for QQ and avoid leaking command output.
        text = text.strip()
        if len(text) > REPLY_LIMIT:
            text = text[: REPLY_LIMIT - 100] + "\n… (回复过长，已截断)"
        await message.reply(content=text)

    async def _run_omp(self, prompt: str, sender_dir: Path) -> str:
        try:
            result = await asyncio.to_thread(
                subprocess.run,
                build_omp_argv(self._config, sender_dir, prompt),
                cwd=str(sender_dir),
                stdin=subprocess.DEVNULL,
                capture_output=True,
                text=True,
                encoding="utf-8",
                errors="replace",
                timeout=self._config.timeout_seconds,
                env=child_env(self._config, sender_dir),
            )
        except subprocess.TimeoutExpired:
            return "omp 执行超时。"
        except OSError as error:
            _log.warning("Unable to start omp (%s)", type(error).__name__)
            return "omp 无法启动。"
        if result.returncode != 0:
            _log.warning("omp exited with status %s", result.returncode)
            return "omp 执行失败。"
        return result.stdout.strip() or "omp 未返回内容。"

    async def on_c2c_message_create(self, message: C2CMessage):
        openid = message.author.user_openid
        if not user_allowed(self._config, openid):
            _log.debug("denied c2c sender: %r", openid)
            await self._reply(message, DENIED_REPLY)
            return
        await self._run_for_sender(message, sender=f"c2c:{openid}", prompt=(message.content or "").strip())

    async def on_group_at_message_create(self, message: GroupMessage):
        if _log.isEnabledFor(logging.DEBUG):
            _log.debug(
                "group message: group_openid=%s member_openid=%s",
                message.group_openid,
                message.author.member_openid,
            )
        group_openid = message.group_openid
        member_openid = message.author.member_openid
        if not group_allowed(self._config, group_openid, member_openid):
            _log.debug("denied group sender: group=%r member=%r", group_openid, member_openid)
            await self._reply(message, DENIED_REPLY)
            return
        await self._run_for_sender(
            message,
            sender=f"group:{group_openid}:{member_openid}",
            prompt=(message.content or "").strip(),
        )

    async def _run_for_sender(self, message, *, sender: str, prompt: str) -> None:
        if not prompt:
            return
        if len(prompt) > PROMPT_LIMIT:
            await self._reply(message, f"请求最多可输入 {PROMPT_LIMIT} 个字符。")
            return
        sender_dir = sender_state_dir(self._config, sender)
        answer = await self._run_omp(prompt, sender_dir)
        await self._reply(message, answer)


def main() -> None:
    load_dotenv()
    try:
        config = load_config()
    except ConfigError as error:
        print(f"拒绝启动：\n{error}", file=sys.stderr)
        raise SystemExit(2)

    # botpy.Client calls asyncio.get_event_loop() in __init__, which is
    # deprecated without a running loop (Python 3.12+) and removed later, so
    # provide the loop the client will run on explicitly.
    loop = asyncio.new_event_loop()
    asyncio.set_event_loop(loop)
    try:
        client = OmpBridge(
            config,
            intents=botpy.Intents(public_messages=True, direct_message=True, public_guild_messages=True),
            is_sandbox=config.sandbox,
        )
        client.run(appid=config.app_id, secret=config.app_secret)
    finally:
        asyncio.set_event_loop(None)
        if not loop.is_closed():
            loop.close()


if __name__ == "__main__":
    main()
