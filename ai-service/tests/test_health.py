import asyncio

import httpx

from app.main import app


def test_healthcheck():
    async def request_healthcheck():
        transport = httpx.ASGITransport(app=app)
        async with httpx.AsyncClient(transport=transport, base_url="http://test") as client:
            return await client.get("/healthz")

    response = asyncio.run(request_healthcheck())

    assert response.status_code == 200
    assert response.json() == {"status": "ok", "service": "mizan-ai"}
