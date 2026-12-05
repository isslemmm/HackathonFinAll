import json

import httpx

from .llm_client import ProviderRequestError, StructuredInterpreter, SYSTEM_INSTRUCTION, configured_timeout, setting

DEFAULT_GROQ_MODEL = "openai/gpt-oss-120b"
GROQ_COMPLETIONS_URL = "https://api.groq.com/openai/v1/chat/completions"
STRICT_MODELS = {DEFAULT_GROQ_MODEL, "openai/gpt-oss-20b"}

# Groq strict mode requires every declared field. Nullable prose permits the model
# to omit a suggestion semantically while still conforming to the wire schema.
CHOICE_FIELDS = {
    "item": {"type": "string"},
    "option": {"type": "string"},
    "evidence_refs": {"type": "array", "items": {"type": "string"}},
    "question": {"type": ["string", "null"]},
    "hypothesis": {"type": ["string", "null"]},
}
WIRE_SCHEMA = {
    "type": "object",
    "properties": {
        "choices": {"type": "array", "items": {
            "type": "object", "properties": CHOICE_FIELDS,
            "required": list(CHOICE_FIELDS), "additionalProperties": False,
        }},
    },
    "required": ["choices"],
    "additionalProperties": False,
}


class GroqInterpreter(StructuredInterpreter):
    source = "GROQ"

    @classmethod
    def from_environment(cls) -> "GroqInterpreter":
        return cls(setting("GROQ_API_KEY"), setting("GROQ_MODEL") or DEFAULT_GROQ_MODEL,
                   configured_timeout())

    @property
    def total_budget(self) -> float:
        return self.timeout_seconds

    async def _generate(self, package: dict) -> str | None:
        strict = self.model in STRICT_MODELS
        instruction = SYSTEM_INSTRUCTION
        response_format = {"type": "json_object"}
        if strict:
            response_format = {"type": "json_schema", "json_schema": {
                "name": "mizan_interpretation", "strict": True, "schema": WIRE_SCHEMA,
            }}
        else:
            instruction += " Return a JSON object with this schema: " + json.dumps(WIRE_SCHEMA)
        body = {
            "model": self.model,
            "messages": [
                {"role": "system", "content": instruction},
                {"role": "user", "content": json.dumps(package, ensure_ascii=True)},
            ],
            "response_format": response_format,
            "max_completion_tokens": 4096,
        }
        if strict:
            body["reasoning_effort"] = "low"
        async with httpx.AsyncClient(trust_env=False, timeout=self.timeout_seconds) as client:
            response = await client.post(
                GROQ_COMPLETIONS_URL,
                headers={"Authorization": f"Bearer {self._api_key}"}, json=body,
            )
        if response.status_code != 200:
            raise ProviderRequestError(response.status_code, groq_error_code(response))
        try:
            choice = response.json()["choices"][0]
            content = choice["message"]["content"]
            return content if choice["finish_reason"] == "stop" and isinstance(content, str) else None
        except (ValueError, TypeError, IndexError, KeyError):
            return None


def groq_error_code(response: httpx.Response) -> str:
    status = response.status_code
    if status in (400, 422):
        try:
            error = response.json()["error"]
            code = str(error.get("code", "")).casefold()
            message = str(error.get("message", "")).casefold()
        except (ValueError, TypeError, KeyError, AttributeError):
            code, message = "", ""
        if code in {"model_not_found", "model_decommissioned"}:
            return "MODEL_UNAVAILABLE"
        if code in {"json_validate_failed", "invalid_json_schema"} or "schema" in message:
            return "INVALID_STRUCTURED_OUTPUT"
    return {
        401: "AUTHENTICATION_FAILED", 403: "AUTHENTICATION_FAILED",
        404: "MODEL_UNAVAILABLE", 408: "TIMEOUT", 429: "RATE_LIMITED",
        503: "PROVIDER_UNAVAILABLE", 504: "TIMEOUT",
    }.get(status, "PROVIDER_ERROR")
