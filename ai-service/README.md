# MIZAN AI service

This FastAPI service currently exposes a healthcheck. Spring Boot owns all MariaDB access and financial calculations. Future AI features will receive financial context from Spring Boot through a service interface.

## Installation

Use Python 3.11 or newer. From the repository root, create and activate the local environment and install the dependencies.

```bash
cd ai-service
python3 -m venv .venv
source .venv/bin/activate
python -m pip install -r requirements.txt
```

FastAPI and Pydantic define the API and its response schema. Uvicorn serves the application. Pytest and HTTPX support API testing. The dependency list includes python-dotenv for future local configuration.

## Start the service

From `ai-service/` with the virtual environment active, run:

```bash
uvicorn app.main:app
```

Send a request to the healthcheck.

```bash
curl --fail http://127.0.0.1:8000/healthz
```

`GET /healthz` returns HTTP 200 with this response.

```json
{"status":"ok","service":"mizan-ai"}
```

## Run tests

From `ai-service/` with the virtual environment active, run:

```bash
pytest -q
```

## Financial context fixture

`fixtures/financial_context.json` contains fictional data for a Tunisian grocery store. Financial amounts use integer millimes, with 1 TND equal to 1,000 millimes. The fixture represents a proposed contract for future integration with Spring Boot.

## Local MariaDB verification

The local connection to `mizan` succeeded on MariaDB 10.11.15. `SHOW TABLES` returned `users`, `businesses`, `transactions`, `evidence`, `financial_profiles`, and `sharing_consents`.

Both requested schema descriptions succeeded. The `transactions` table includes `business_id`, `amount_millimes` as `BIGINT`, `transaction_date`, and `provenance`. The `businesses` table includes a unique `user_id`, `activity_type`, and `governorate`.

Spring Boot uses the MariaDB JDBC driver and defaults to the local `mizan` database. Hibernate is configured to validate the schema at startup.
