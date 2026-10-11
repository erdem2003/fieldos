"""Chat model behind the assistant. OpenAI Chat Completions with function calling; the protocol keeps
the provider swappable (and lets tests use a scripted fake)."""

from __future__ import annotations

import json
from dataclasses import dataclass, field
from typing import Protocol

import httpx


@dataclass
class ToolCall:
    id: str
    name: str
    arguments: dict


@dataclass
class ModelReply:
    text: str | None
    tool_calls: list[ToolCall] = field(default_factory=list)


class ModelError(Exception):
    """The provider failed or is not configured."""


class ChatModel(Protocol):
    def complete(self, messages: list[dict], tools: list[dict]) -> ModelReply: ...


class OpenAIChatModel:
    def __init__(
        self, api_key: str, model: str, base_url: str = "https://api.openai.com/v1", timeout: float = 60
    ) -> None:
        self.api_key = api_key
        self.model = model
        self.url = base_url.rstrip("/") + "/chat/completions"
        self.timeout = timeout

    def complete(self, messages: list[dict], tools: list[dict]) -> ModelReply:
        body = {
            "model": self.model,
            "messages": messages,
            "temperature": 0.2,
        }
        if tools:
            body["tools"] = [{"type": "function", "function": t} for t in tools]
        try:
            r = httpx.post(
                self.url,
                json=body,
                headers={"Authorization": f"Bearer {self.api_key}"},
                timeout=self.timeout,
            )
        except httpx.HTTPError as e:
            raise ModelError(f"AI provider unreachable: {e.__class__.__name__}") from e
        if r.status_code != 200:
            # The body may echo request details; keep only the provider's error message.
            try:
                detail = r.json().get("error", {}).get("message", "")
            except ValueError:
                detail = ""
            raise ModelError(f"AI provider error {r.status_code}: {detail[:200]}")
        msg = r.json()["choices"][0]["message"]
        calls = []
        for c in msg.get("tool_calls") or []:
            try:
                args = json.loads(c["function"].get("arguments") or "{}")
            except json.JSONDecodeError:
                args = {}
            calls.append(ToolCall(c["id"], c["function"]["name"], args if isinstance(args, dict) else {}))
        return ModelReply(msg.get("content"), calls)
