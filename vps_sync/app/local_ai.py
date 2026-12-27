"""Dependency-neutral local Ollama helper. Never submits trades."""

import json
import os
import urllib.error
import urllib.request


class LocalAIError(Exception):
    pass


def generate(prompt, timeout=120, num_predict=160):
    if not isinstance(prompt, str) or not prompt.strip():
        raise LocalAIError("AI prompt required")

    model = os.environ.get("LOCAL_AI_MODEL", "qwen3:0.6b").strip()

    body = json.dumps({
        "model": model,
        "prompt": prompt.strip(),
        "stream": False,
        "think": False,
        "options": {
            "num_predict": int(num_predict)
        }
    }).encode("utf-8")

    request = urllib.request.Request(
        "http://127.0.0.1:11434/api/generate",
        data=body,
        headers={"Content-Type": "application/json"},
        method="POST"
    )

    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            data = json.load(response)
    except urllib.error.HTTPError as exc:
        raise LocalAIError(
            "Local AI HTTP " + str(exc.code)
        ) from None
    except (
        urllib.error.URLError,
        ConnectionResetError,
        TimeoutError,
        ValueError,
        OSError
    ):
        raise LocalAIError("Local AI unavailable") from None

    text = data.get("response")
    if not isinstance(text, str) or not text.strip():
        raise LocalAIError("Local AI returned no response")

    return {
        "model": model,
        "response": text.strip()
    }
