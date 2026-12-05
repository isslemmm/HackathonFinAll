from fastapi import FastAPI

from .schemas import HealthResponse

app = FastAPI(title="MIZAN AI")


@app.get("/healthz")
def healthcheck() -> HealthResponse:
    return HealthResponse(status="ok", service="mizan-ai")
