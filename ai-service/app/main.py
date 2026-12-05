from ipaddress import ip_address
from typing import Annotated

from fastapi import Depends, FastAPI, HTTPException, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from pydantic import ValidationError

from .financial_advisor import advise
from .financial_patterns import PatternThresholds
from .groq_provider import GroqInterpreter
from .health_monitor import monitor
from .llm_client import GeminiInterpreter, Interpreter, diagnostic, setting
from .schemas import AdvisorRequest, AdvisorResponse, HealthResponse, MonitorRequest, MonitorResponse

app = FastAPI(title="MIZAN AI")


def require_loopback(request: Request) -> None:
    try:
        is_loopback = request.client is not None and ip_address(request.client.host).is_loopback
    except ValueError:
        is_loopback = False
    if not is_loopback:
        raise HTTPException(status_code=403, detail="Internal endpoints require a loopback connection")


class DisabledInterpreter:
    async def interpret(self, package: dict) -> None:
        return None


def configured_interpreter() -> Interpreter:
    provider = setting("LLM_PROVIDER", "groq").casefold()
    if provider == "groq":
        return GroqInterpreter.from_environment()
    if provider == "gemini":
        return GeminiInterpreter.from_environment()
    if provider != "none":
        diagnostic("INVALID_PROVIDER_CONFIG", stage="provider_selection")
    return DisabledInterpreter()


def configured_thresholds() -> PatternThresholds:
    try:
        return PatternThresholds.model_validate_json(setting("MIZAN_PATTERN_THRESHOLDS", "{}"))
    except ValidationError:
        raise HTTPException(status_code=503, detail="Invalid financial pattern configuration") from None


@app.exception_handler(RequestValidationError)
async def invalid_request(_: Request, exc: RequestValidationError) -> JSONResponse:
    # Avoid returning merchant-supplied values, unknown field names or parser context.
    return JSONResponse(status_code=422, content={
        "detail": "Request does not match the API contract",
        "error_types": sorted({error["type"] for error in exc.errors()}),
    })


@app.get("/healthz")
def healthcheck() -> HealthResponse:
    return HealthResponse(status="ok", service="mizan-ai")


@app.post("/internal/monitor/analyze", dependencies=[Depends(require_loopback)])
async def analyze_monitor(
    request: MonitorRequest,
    thresholds: Annotated[PatternThresholds, Depends(configured_thresholds)],
    interpreter: Annotated[Interpreter, Depends(configured_interpreter)],
) -> MonitorResponse:
    return await monitor(request, thresholds, interpreter)


@app.post("/internal/advisor/ask", dependencies=[Depends(require_loopback)])
async def ask_advisor(
    request: AdvisorRequest,
    thresholds: Annotated[PatternThresholds, Depends(configured_thresholds)],
    interpreter: Annotated[Interpreter, Depends(configured_interpreter)],
) -> AdvisorResponse:
    return await advise(request, thresholds, interpreter)
