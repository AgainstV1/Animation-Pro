"""Configuration loading, validation, and atomic persistence for animation_pro_mcp."""

from __future__ import annotations

import json
import os
import secrets
import tempfile
from dataclasses import asdict, dataclass, field
from pathlib import Path
from typing import Any

VALID_PYTHON_EXEC_MODES = frozenset({"enabled_with_audit", "disabled", "confirm"})
DEFAULT_CONFIG_FILENAME = "animation_pro_mcp_config.json"


def generate_token(nbytes: int = 32) -> str:
    """Generate a cryptographically strong URL-safe Bearer token."""
    return secrets.token_urlsafe(nbytes)


def _parse_bool(value: Any, default: bool = False) -> bool:
    if isinstance(value, bool):
        return value
    if isinstance(value, str):
        lowered = value.strip().lower()
        if lowered in {"1", "true", "yes", "on"}:
            return True
        if lowered in {"0", "false", "no", "off"}:
            return False
    return default


def _parse_list(value: Any) -> list[str]:
    if value is None:
        return []
    if isinstance(value, list):
        return [str(item).strip() for item in value if str(item).strip()]
    if isinstance(value, str):
        return [item.strip() for item in value.split(",") if item.strip()]
    return []


@dataclass
class McpConfig:
    """Runtime configuration for the embedded Animation Pro MCP server."""

    host: str = "127.0.0.1"
    port: int = 9876
    lan_enabled: bool = False
    bearer_token: str = ""
    trust_loopback: bool = False
    python_exec_mode: str = "enabled_with_audit"
    ui_bridge_port: int = 9877
    ui_bridge_token: str = ""
    output_dir: str = ""
    max_queue_size: int = 64
    dispatch_timeout_sec: float = 30.0
    allowed_origins: list[str] = field(default_factory=list)
    include_all_bpy_default: bool = False
    max_request_bytes: int = 10 * 1024 * 1024

    def __post_init__(self) -> None:
        self.validate()

    def validate(self) -> None:
        """Validate and normalize configuration values."""
        if not isinstance(self.host, str) or not self.host.strip():
            raise ValueError("host must be a non-empty string")
        self.host = self.host.strip()

        self.port = int(self.port)
        if self.port != 0 and not (1024 <= self.port <= 65535):
            raise ValueError(f"port must be 0 or in 1024..65535, got {self.port}")

        self.lan_enabled = bool(self.lan_enabled)
        self.trust_loopback = bool(self.trust_loopback)

        if self.python_exec_mode not in VALID_PYTHON_EXEC_MODES:
            raise ValueError(
                f"python_exec_mode must be one of {sorted(VALID_PYTHON_EXEC_MODES)}, "
                f"got {self.python_exec_mode!r}"
            )

        self.ui_bridge_port = int(self.ui_bridge_port)
        if self.ui_bridge_port != 0 and not (1 <= self.ui_bridge_port <= 65535):
            raise ValueError(
                f"ui_bridge_port must be 0 or in 1..65535, got {self.ui_bridge_port}"
            )

        self.max_queue_size = int(self.max_queue_size)
        if self.max_queue_size < 1:
            raise ValueError(f"max_queue_size must be >= 1, got {self.max_queue_size}")

        self.dispatch_timeout_sec = float(self.dispatch_timeout_sec)
        if self.dispatch_timeout_sec <= 0:
            raise ValueError(
                f"dispatch_timeout_sec must be > 0, got {self.dispatch_timeout_sec}"
            )

        self.max_request_bytes = int(self.max_request_bytes)
        if self.max_request_bytes < 1024:
            raise ValueError(
                f"max_request_bytes must be >= 1024, got {self.max_request_bytes}"
            )

        self.allowed_origins = _parse_list(self.allowed_origins)

    @property
    def bind_host(self) -> str:
        """Return the socket host to bind, honoring lan_enabled."""
        if self.lan_enabled and self.host in {"127.0.0.1", "localhost", "::1"}:
            return "0.0.0.0"
        return self.host

    @property
    def effective_trust_loopback(self) -> bool:
        """Loopback trust is automatically disabled when LAN mode is enabled."""
        if self.lan_enabled:
            return False
        return self.trust_loopback

    def ensure_output_dir(self) -> Path:
        """Return the configured output directory (falling back to cwd/output)."""
        target = Path(self.output_dir) if self.output_dir else Path.cwd() / "animation_pro_output"
        target.mkdir(parents=True, exist_ok=True)
        return target

    def to_dict(self) -> dict[str, Any]:
        """Serialize config to a JSON-compatible dictionary."""
        return asdict(self)


def _apply_dict(raw: dict[str, Any], data: dict[str, Any]) -> None:
    str_keys = {
        "host",
        "bearer_token",
        "python_exec_mode",
        "ui_bridge_token",
        "output_dir",
    }
    int_keys = {"port", "ui_bridge_port", "max_queue_size", "max_request_bytes"}
    float_keys = {"dispatch_timeout_sec"}
    bool_keys = {"lan_enabled", "trust_loopback", "include_all_bpy_default"}

    for key in str_keys:
        if key in raw and raw[key] is not None:
            data[key] = str(raw[key])
    for key in int_keys:
        if key in raw and raw[key] is not None:
            data[key] = int(raw[key])
    for key in float_keys:
        if key in raw and raw[key] is not None:
            data[key] = float(raw[key])
    for key in bool_keys:
        if key in raw and raw[key] is not None:
            data[key] = _parse_bool(raw[key])
    if "allowed_origins" in raw and raw["allowed_origins"] is not None:
        data["allowed_origins"] = _parse_list(raw["allowed_origins"])


def _apply_env_overrides(data: dict[str, Any]) -> None:
    env_map = {
        "ANIMATION_PRO_MCP_HOST": ("host", str),
        "ANIMATION_PRO_MCP_PORT": ("port", int),
        "ANIMATION_PRO_MCP_LAN_ENABLED": ("lan_enabled", _parse_bool),
        "ANIMATION_PRO_MCP_BEARER_TOKEN": ("bearer_token", str),
        "ANIMATION_PRO_MCP_TRUST_LOOPBACK": ("trust_loopback", _parse_bool),
        "ANIMATION_PRO_MCP_PYTHON_EXEC_MODE": ("python_exec_mode", str),
        "ANIMATION_PRO_MCP_UI_BRIDGE_PORT": ("ui_bridge_port", int),
        "ANIMATION_PRO_MCP_UI_BRIDGE_TOKEN": ("ui_bridge_token", str),
        "ANIMATION_PRO_MCP_OUTPUT_DIR": ("output_dir", str),
        "ANIMATION_PRO_MCP_MAX_QUEUE_SIZE": ("max_queue_size", int),
        "ANIMATION_PRO_MCP_DISPATCH_TIMEOUT_SEC": ("dispatch_timeout_sec", float),
        "ANIMATION_PRO_MCP_ALLOWED_ORIGINS": ("allowed_origins", _parse_list),
        "ANIMATION_PRO_MCP_INCLUDE_ALL_BPY": ("include_all_bpy_default", _parse_bool),
        "ANIMATION_PRO_MCP_MAX_REQUEST_BYTES": ("max_request_bytes", int),
    }
    for env_key, (field_name, converter) in env_map.items():
        val = os.environ.get(env_key)
        if val is not None and val != "":
            data[field_name] = converter(val)


def find_default_config_path() -> Path | None:
    """Resolve the default config file path from environment or standard locations."""
    env_path = os.environ.get("ANIMATION_PRO_MCP_CONFIG")
    if env_path:
        return Path(env_path)
    candidates = [
        Path.cwd() / DEFAULT_CONFIG_FILENAME,
        Path(__file__).resolve().parent / DEFAULT_CONFIG_FILENAME,
    ]
    for candidate in candidates:
        if candidate.is_file():
            return candidate
    return None


def load_config(path: str | os.PathLike[str] | None = None) -> McpConfig:
    """Load McpConfig from JSON file (if present) and apply environment overrides."""
    data: dict[str, Any] = {}
    config_path = Path(path) if path is not None else find_default_config_path()
    if config_path is not None and config_path.is_file():
        with config_path.open("r", encoding="utf-8") as fh:
            raw = json.load(fh)
        if not isinstance(raw, dict):
            raise ValueError(f"Config file {config_path} must contain a JSON object")
        _apply_dict(raw, data)

    _apply_env_overrides(data)

    if not data.get("bearer_token") and not _parse_bool(data.get("trust_loopback"), False):
        data["bearer_token"] = generate_token(32)

    return McpConfig(**data)


def save_config_atomic(config: McpConfig, path: str | os.PathLike[str]) -> Path:
    """Atomically write McpConfig JSON to disk (write temp + fsync + replace)."""
    config.validate()
    target = Path(path)
    target.parent.mkdir(parents=True, exist_ok=True)
    payload = json.dumps(config.to_dict(), indent=2, sort_keys=True) + "\n"

    fd, tmp_name = tempfile.mkstemp(
        prefix=".animation_pro_mcp_cfg_",
        suffix=".tmp",
        dir=str(target.parent),
    )
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as fh:
            fh.write(payload)
            fh.flush()
            os.fsync(fh.fileno())
        os.replace(tmp_name, target)
    except Exception:
        try:
            os.unlink(tmp_name)
        except OSError:
            pass
        raise
    return target
