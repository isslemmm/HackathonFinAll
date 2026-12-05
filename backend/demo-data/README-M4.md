# M4 demo dataset

This dataset is fictitious and is loaded only by an explicitly invoked integration test. It is not a Spring startup runner and does not write to the development database `mizan`.

## Isolated setup and seed command

Run from the `backend` directory. The preparation step reads the reference DDL at `C:\Users\ghass\Downloads\mizan_schema.sql`, retargets only `CREATE DATABASE` and `USE` to `mizan_m4_demo_01`, and creates or reuses that isolated schema. A complete six-table schema is reused without DDL; a partial schema causes the process to stop for manual inspection. No `DROP`, `DELETE`, truncate, or migration is issued.

```powershell
cd C:\Users\ghass\IdeaProjects\HackathonFinAll\backend
$env:DB_USER = 'root'
$env:DB_PASSWORD = ''
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\demo-data\seed-m4-demo.ps1
```

To use a different local MariaDB account, set `DB_USER` and `DB_PASSWORD` in the current PowerShell session before running the command. The credentials are passed to the test process through environment variables, not printed by the script. To use another copy of the reference DDL:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\demo-data\seed-m4-demo.ps1 -SchemaFile 'D:\path\mizan_schema.sql' -DemoSchema 'mizan_m4_demo_02'
```

The script runs two explicit tests in sequence:

1. `M4DemoSchemaProvisionIT`: creates the isolated schema from the supplied DDL, or verifies and reuses the existing six-table schema.
2. `M4DemoDataSeedIT`: idempotently inserts fictitious records, verifies the actual Financial Engine against MariaDB with `ddl-auto=validate`, and writes generated account IDs to `target/m4-demo-identifiers.txt`.

Rerunning it reuses matching accounts and transaction markers. Conflicting rows or a partial schema cause a failure instead of overwriting existing data. Runtime evidence text fixtures are generated under the ignored `target/m4-demo-evidence` directory, with matching `evidence` rows and SHA-256 values. They are fictional, plain-text fixtures and do not represent real receipts.

## Accounts

The seeder creates the following accounts in the isolated demo database:

| Role | Email | Business | ID source |
|---|---|---|---|
| M4 demo merchant | `m4-demo@mizan.test` | `Épicerie MIZAN Démo` | Generated `userId` and `businessId` are printed by the seed command and saved to `target/m4-demo-identifiers.txt`. |
| Isolation control | `m4-demo-control@mizan.test` | `Commerce témoin M4` | Generated IDs are printed and saved in the same file. |

The isolated M4 demo account uses the test-only password `MizanM4Demo!2026` so it can log in through the existing JWT API. Do not reuse this demo credential outside the isolated demo schema. Financial Passport endpoints require `Authorization: Bearer <token>`; the JWT subject is resolved to `users.id` server-side. `X-Merchant-Id` alone is not accepted by the current JWT-protected API.

The control business has one fictional `SALES` transaction of `999999999` millimes on 2026-01-15. The demo merchant's totals must not include it; it exists only to verify business isolation.

## Expected demo merchant results

All values are integer millimes. The net flow is revenue minus expenses.

| Month | Revenue | Expense | Net flow | Transactions |
|---|---:|---:|---:|---:|
| 2025-09 | 480000 | 320000 | 160000 | 4 |
| 2025-10 | 550000 | 365000 | 185000 | 6 |
| 2025-11 | 570000 | 370000 | 200000 | 5 |
| 2025-12 | 600000 | 400000 | 200000 | 5 |
| 2026-01 | 640000 | 425000 | 215000 | 6 |
| 2026-02 | 710000 | 465000 | 245000 | 6 |
| 2026-03 | 800000 | 505000 | 295000 | 7 |
| 2026-04 | 860000 | 540000 | 320000 | 6 |
| **Sep 2025–Apr 2026** | **5210000** | **3390000** | **1820000** | **45** |

The January–April comparison against September–December is:

| Indicator | Previous | Current | Change | Change % |
|---|---:|---:|---:|---:|
| Revenue | 2200000 | 3010000 | +810000 | +36.82% |
| Expense | 1455000 | 1935000 | +480000 | +32.99% |
| Net flow | 745000 | 1075000 | +330000 | +44.30% |

The seed verification asserts these exact monthly values, category totals, provenance totals, period comparison, and control-business isolation by calling `FinancialEngineService` against the seeded MariaDB schema. `JUSTIFIEE` rows each have one synthetic evidence metadata record and a matching local text fixture; that label does not claim official authenticity.

## Verifying through the REST API

Run the backend against the isolated database in a separate terminal. This sample JWT secret is for local demonstration only; use a distinct strong secret outside the demo environment.

```powershell
cd C:\Users\ghass\IdeaProjects\HackathonFinAll\backend
$env:DB_URL = 'jdbc:mariadb://localhost:3306/mizan_m4_demo_01'
$env:DB_USER = 'root'
$env:DB_PASSWORD = ''
$env:JWT_SECRET = 'bWl6YW4tbTQtZGVtby10ZXN0LXNlY3JldC1mb3ItanV0LTIwMjY='
.\mvnw.cmd spring-boot:run
```

Log in with `POST /api/auth/login` using email `m4-demo@mizan.test` and the test-only password above. Send the returned token as `Authorization: Bearer <token>` to `POST /api/financial-passports`, `GET /api/financial-passports`, and `GET /api/financial-passports/{profileId}/pdf`. The server reads `users.id` from the JWT subject, resolves the business itself, and checks profile ownership before download. No business ID is accepted from the client.

For the full-period passport use `periodStart=2025-09-01`, `periodEnd=2026-04-30`; for a four-month comparison use `periodStart=2026-01-01`, `periodEnd=2026-04-30`. The passport JSON includes `monthlySummaries` and `periodComparison`; the seeder asserts expected values directly against the engine.

The demo integration tests are conditional and run explicitly through the seed script or with Maven system properties.