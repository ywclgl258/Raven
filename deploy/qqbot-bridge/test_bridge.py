"""Offline self-tests for the QQ Bot -> omp bridge (no QQ connection, no subprocess).

Run:
    python -m unittest discover -s deploy/qqbot-bridge -p "test_bridge.py" -v
"""

from __future__ import annotations

import asyncio
import os
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

import bridge

BASE_ENV = {
    "QQ_BOT_APP_ID": "123",
    "QQ_BOT_APP_SECRET": "secret",
    "OMP_REPO_ROOT": os.getcwd(),
    "QQ_BOT_STATE_ROOT": str(Path(tempfile.gettempdir()) / "raven-bridge-test-state"),
    "OMP_COMMAND": sys.executable,
    "OMP_TIMEOUT_SECONDS": "300",
    "OMP_MAX_COST_USD": "2.00",
    "QQ_BOT_ALLOWED_USERS": "user-1",
    "QQ_BOT_ALLOWED_GROUPS": "group-1",
}


class ConfigTest(unittest.TestCase):
    def test_valid_config_loads(self):
        with mock.patch.dict(os.environ, BASE_ENV, clear=True):
            config = bridge.load_config()
        self.assertEqual(config.allowed_users, frozenset({"user-1"}))
        self.assertEqual(config.allowed_groups, frozenset({"group-1"}))
        self.assertEqual(config.timeout_seconds, 300)
        self.assertEqual(config.max_cost_usd, 2.0)
        self.assertEqual(config.extra_child_env_names, ())

    def test_extra_child_env_names_parse(self):
        env = {**BASE_ENV, "QQ_BOT_CHILD_ENV_EXTRA": "ANTHROPIC_API_KEY, OPENAI_API_KEY"}
        with mock.patch.dict(os.environ, env, clear=True):
            config = bridge.load_config()
        self.assertEqual(config.extra_child_env_names, ("ANTHROPIC_API_KEY", "OPENAI_API_KEY"))

    def test_invalid_child_env_name_rejected(self):
        env = {**BASE_ENV, "QQ_BOT_CHILD_ENV_EXTRA": "ok_name, bad name!"}
        with mock.patch.dict(os.environ, env, clear=True):
            with self.assertRaises(bridge.ConfigError):
                bridge.load_config()

    def test_bridge_secret_cannot_be_added_to_child_env(self):
        env = {**BASE_ENV, "QQ_BOT_CHILD_ENV_EXTRA": "QQ_BOT_APP_SECRET"}
        with mock.patch.dict(os.environ, env, clear=True):
            with self.assertRaises(bridge.ConfigError):
                bridge.load_config()

    def test_incompatible_omp_flags_rejected(self):
        for flag in ("--continue", "--hook", "-e", "--resume", "--fork", "--goal"):
            env = {**BASE_ENV, "OMP_EXTRA_ARGS": f"--model gpt-5.2 {flag}"}
            with mock.patch.dict(os.environ, env, clear=True):
                with self.assertRaises(bridge.ConfigError, msg=flag):
                    bridge.load_config()

    def test_empty_allowlists_rejected(self):
        env = {**BASE_ENV, "QQ_BOT_ALLOWED_USERS": "", "QQ_BOT_ALLOWED_GROUPS": ""}
        with mock.patch.dict(os.environ, env, clear=True):
            with self.assertRaises(bridge.ConfigError) as caught:
                bridge.load_config()
        self.assertIn("allowlist", str(caught.exception))

    def test_missing_credentials_rejected(self):
        env = {**BASE_ENV, "QQ_BOT_APP_SECRET": ""}
        with mock.patch.dict(os.environ, env, clear=True):
            with self.assertRaises(bridge.ConfigError):
                bridge.load_config()

    def test_invalid_repo_root_rejected(self):
        env = {**BASE_ENV, "OMP_REPO_ROOT": "Z:/definitely/not/here"}
        with mock.patch.dict(os.environ, env, clear=True):
            with self.assertRaises(bridge.ConfigError):
                bridge.load_config()

    def test_invalid_limits_rejected(self):
        for name, value in (("OMP_TIMEOUT_SECONDS", "-1"), ("OMP_MAX_COST_USD", "0")):
            env = {**BASE_ENV, name: value}
            with mock.patch.dict(os.environ, env, clear=True):
                with self.assertRaises(bridge.ConfigError, msg=f"{name}={value}"):
                    bridge.load_config()


class AllowlistTest(unittest.TestCase):
    def setUp(self):
        with mock.patch.dict(os.environ, BASE_ENV, clear=True):
            self.config = bridge.load_config()

    def test_c2c_denies_missing_identity(self):
        self.assertFalse(bridge.user_allowed(self.config, None))
        self.assertFalse(bridge.user_allowed(self.config, ""))
        self.assertFalse(bridge.user_allowed(self.config, "stranger"))

    def test_c2c_allows_listed_user(self):
        self.assertTrue(bridge.user_allowed(self.config, "user-1"))

    def test_group_denies_unlisted_group(self):
        self.assertFalse(bridge.group_allowed(self.config, "group-2", "user-1"))
        self.assertFalse(bridge.group_allowed(self.config, None, "user-1"))

    def test_group_denies_unlisted_member_when_user_allowlist_set(self):
        self.assertFalse(bridge.group_allowed(self.config, "group-1", "stranger"))

    def test_group_allows_listed_group_and_member(self):
        self.assertTrue(bridge.group_allowed(self.config, "group-1", "user-1"))

    def test_group_without_a_sender_allowlist_refuses_to_start(self):
        env = {**BASE_ENV, "QQ_BOT_ALLOWED_USERS": ""}
        with mock.patch.dict(os.environ, env, clear=True):
            with self.assertRaises(bridge.ConfigError):
                bridge.load_config()


class ChildIsolationTest(unittest.TestCase):
    def setUp(self):
        with mock.patch.dict(os.environ, BASE_ENV, clear=True):
            self.config = bridge.load_config()

    def test_child_env_contains_only_passthrough_and_isolation_vars(self):
        env_for_child = bridge.child_env(self.config, Path("/tmp/state/s-1"))
        self.assertNotIn("QQ_BOT_APP_SECRET", env_for_child)
        self.assertNotIn("QQ_BOT_APP_ID", env_for_child)
        self.assertEqual(env_for_child["OMP_PROFILE"], "qqbot-bridge")
        self.assertEqual(Path(env_for_child["PI_CONFIG_DIR"]), Path("/tmp/state/s-1/config"))
        self.assertEqual(Path(env_for_child["PI_CODING_AGENT_DIR"]), Path("/tmp/state/s-1/agent"))

    def test_extra_child_env_names_pass_selected_vars_only(self):
        poisoned = {
            **BASE_ENV,
            "QQ_BOT_CHILD_ENV_EXTRA": "ANTHROPIC_API_KEY",
            "ANTHROPIC_API_KEY": "sk-test",
            "RAVEN_SIGNING_PASSWORD": "hunter2",
        }
        with mock.patch.dict(os.environ, poisoned, clear=True):
            config = bridge.load_config()
            env_for_child = bridge.child_env(config, Path("/tmp/state/s-1"))
        self.assertEqual(env_for_child.get("ANTHROPIC_API_KEY"), "sk-test")
        self.assertNotIn("RAVEN_SIGNING_PASSWORD", env_for_child)

    def test_child_env_never_leaks_arbitrary_parent_env(self):
        poisoned = {
            **BASE_ENV,
            "RAVEN_SIGNING_PASSWORD": "hunter2",
            "GITHUB_TOKEN": "ghs_token",
        }
        with mock.patch.dict(os.environ, poisoned, clear=True):
            env_for_child = bridge.child_env(self.config, Path("/tmp/state/s-1"))
        self.assertNotIn("RAVEN_SIGNING_PASSWORD", env_for_child)
        self.assertNotIn("GITHUB_TOKEN", env_for_child)

    def test_sender_state_dir_per_sender_and_no_collision(self):
        with tempfile.TemporaryDirectory() as root:
            config = mock.Mock(spec=bridge.Config)
            config.state_root = Path(root)
            dir_a = bridge.sender_state_dir(config, "c2c:user-a")
            dir_b = bridge.sender_state_dir(config, "group:g1:user-a")
            dir_a2 = bridge.sender_state_dir(config, "c2c:user-a")
            self.assertNotEqual(dir_a, dir_b)
            self.assertEqual(dir_a, dir_a2)
            self.assertTrue((dir_a / "agent").is_dir())
            self.assertTrue((dir_a / "config").is_dir())
            # The digest suffix separates keys with the same sanitized head.
            first = bridge.session_key("c2c:a_b")
            second = bridge.session_key("c2c:a|b")
            self.assertNotEqual(first, second)
            self.assertNotIn("|", first)
            self.assertNotIn("|", second)

    def test_argv_is_restricted_print_mode(self):
        sender_dir = Path("isolated-sender-state")
        argv = bridge.build_omp_argv(self.config, sender_dir, "hello")
        self.assertEqual(argv[argv.index("--cwd") + 1], str(sender_dir))
        self.assertEqual(argv[0], self.config.omp_command[0])
        self.assertIn("-p", argv)
        self.assertIn("--no-tools", argv)
        self.assertIn("--no-context-files", argv)
        self.assertIn("--no-session", argv)
        self.assertIn("--offline", argv)
        self.assertEqual(argv.count("--offline"), 1)
        self.assertIn("--max-cost", argv)
        self.assertIn("--", argv)
        # The prompt arrives after the end-of-options separator.
        self.assertEqual(argv[argv.index("--", 1) + 1], "hello")
        for forbidden in ("-c", "--continue", "--resume", "--hook", "-e"):
            self.assertNotIn(forbidden, argv, msg=forbidden)


class OutputBoundTest(unittest.TestCase):
    def test_reply_bound(self):
        with mock.patch.dict(os.environ, BASE_ENV, clear=True):
            config = bridge.load_config()
        sent = {}

        class Message:
            content = ""

            async def reply(self, **kwargs):
                sent["content"] = kwargs["content"]

        async def _run():
            client = bridge.OmpBridge(config, intents=mock.Mock())
            message = Message()
            long_text = "x" * 5000
            await client._reply(message, long_text)

        asyncio.run(_run())
        self.assertLessEqual(len(sent["content"]), bridge.REPLY_LIMIT)


if __name__ == "__main__":
    unittest.main()
