from secrets import compare_digest
from typing import Annotated

from fastapi import Depends, FastAPI, HTTPException, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from pydantic import ValidationError

from .financial_advisor import advise
from .financial_patterns import PatternThresholds
from .health_monitor import monitor
from .llm_client import GeminiInterpreter, Interpreter, setting
from .schemas import AdvisorRequest, AdvisorResponse, HealthResponse, MonitorRequest, MonitorResponse

app = FastAPI(title="MIZAN AI")

bearer = HTTPBearer(auto_error=False)


def require_internal_access(
    credentials: Annotated[HTTPAuthorizationCredentials | None, Depends(bearer)],
) -> None:
    expected = setting("MIZAN_INTERNAL_API_KEY")
    if len(expected) < 32:
        raise HTTPException(status_code=503, detail="Internal service access is not configured")
    if credentials is None or not compare_digest(credentials.credentials.encode(), expected.encode()):
        raise HTTPException(status_code=401, detail="Invalid internal credentials",
                            headers={"WWW-Authenticate": "Bearer"})


def configured_interpreter() -> Interpreter:
    return GeminiInterpreter.from_environment()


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


@app.post("/internal/monitor/analyze", dependencies=[Depends(require_internal_access)])
async def analyze_monitor(
    request: MonitorRequest,
    thresholds: Annotated[PatternThresholds, Depends(configured_thresholds)],
    interpreter: Annotated[Interpreter, Depends(configured_interpreter)],
) -> MonitorResponse:
    return await monitor(request, thresholds, interpreter)


@app.post("/internal/advisor/ask", dependencies=[Depends(require_internal_access)])
async def ask_advisor(
    request: AdvisorRequest,
    thresholds: Annotated[PatternThresholds, Depends(configured_thresholds)],
    interpreter: Annotated[Interpreter, Depends(configured_interpreter)],
) -> AdvisorResponse:
    return await advise(request, thresholds, interpreter)
