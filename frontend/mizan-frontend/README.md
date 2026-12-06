# MIZAN Angular

The existing MIZAN pages use Angular 22 and the API at `http://localhost:8081`. The API origin is defined in [config.ts](src/app/core/config.ts). Use Node.js 22.22.3 or later on the 22.x line, Node.js 24.15 or later on the 24.x line, or Node.js 26, with the npm version declared in `package.json`.

## Run locally

1. Run the Spring Boot and FastAPI services using the [backend integration instructions](../../ai-service/README.md#spring-boot-merchant-api). Spring Boot needs the MariaDB datasource and a locally configured `JWT_SECRET`. FastAPI listens on loopback.
2. From this directory, run `npm ci` and `npm start`.
3. Open `http://localhost:4200`. This origin matches the backend CORS configuration.

Create a merchant in **Inscription** or sign in with an existing account. Registration creates the user and business through Spring Boot and opens the dashboard with the JWT from that response. **Saisie** opens the editable transaction draft. Select a category, enter an amount in TND, and confirm. The transaction list reloads from Spring Boot after confirmation. Acknowledged rows are removed from the draft as they are saved. If the outcome of a request is unclear, consult the ledger before re-entering the affected transaction.

Open **Monitor** in the authenticated top navigation, select a reporting month, and review the recorded figures and findings. Open **Assistant** to discuss a month and run financial scenarios. It keeps up to six prior conversation turns for the active month in memory. Both pages default to the previous completed month and use the merchant ledger assembled by Spring Boot.

Transaction entry is manual. The Financial Advisor answers questions about recorded transactions.

## Financial Passport

From **Tableau de bord**, click the existing **Générer mon passeport** entry to open the authenticated `/financial-passport` page. Select inclusive start/end dates, generate a document, inspect the returned snapshot, and download its PDF. **Mes passeports** lists immutable snapshots newest first and refreshes after generation. The page uses the existing cream, forest-green, burgundy and gold tokens; the horizontal navigation remains unchanged.

The frontend calls only Spring Boot: `POST /api/financial-passports` with `{ periodStart, periodEnd }`, `GET /api/financial-passports`, and `GET /api/financial-passports/{id}/pdf`. All use the existing JWT interceptor and API_URL. Downloads request an authenticated Blob, use Content-Disposition when available with a safe PDF filename fallback, and revoke their temporary object URL. Returned integer millimes go through the existing TND pipe once; no financial calculation or PDF generation runs in Angular. Generation timestamps are displayed as the backend's recorded Tunis wall-clock time.

Generation needs MariaDB, the backend and its installed compatible Chromium; FastAPI/Groq are independent. See [renderer setup](../../backend/FINANCIAL_PASSPORT_RENDERER.md). Missing Chromium returns a friendly availability message. Raw backend errors, paths and credentials are never rendered. A 401 follows the existing session-expiration flow; foreign or missing passports show a neutral unavailable message. Requests and displayed data are cleared when the merchant changes.

## Build and test

```bash
npm run build
npm test -- --watch=false
```

The tests verify JWT request scoping, registration, response mapping, exact millime conversion, confirmation behavior, existing Monitor/Assistant flows, and passport navigation, period validation, duplicate submission, history, downloads and errors.

### Optional real browser verification

Playwright is a development-only dependency. It uses the installed Chromium matching version 1.65.2. The test is skipped unless `MIZAN_PASSPORT_E2E_API` is explicitly set. Start Angular normally on `http://localhost:4200` and a **separate** backend on `http://127.0.0.1:18081` with:

- `DB_URL=jdbc:mariadb://127.0.0.1:3306/mizan_m4_demo_01` and the local demo database credentials.
- The isolated dataset prepared through [the M4 demo instructions](../../backend/demo-data/README-M4.md), including its documented test-only JWT secret and merchant login.
- `MIZAN_STORAGE_PATH` pointing to the existing M4 demo PDF storage (`backend/target/m4-demo-pdf-storage` for the integration-test fixture), so older demo PDF metadata still resolves to the original files.
- `--server.port=18081` as a backend argument.

Never run the fixture browser test against the main `mizan` database. It appends two real passport snapshots and registers a fictional isolation-control account in the isolated schema; it never deletes prior data. Stop only the separate test backend after verification.

```powershell
$env:MIZAN_PASSPORT_E2E_API = 'http://127.0.0.1:18081'
npm.cmd run test:e2e:passport
```

The test-only browser transport proxy forwards the app's configured `localhost:8081` requests to the real isolated backend on `18081`. It supplies no mock API responses and does not change production API_URL or interrupt an existing backend on 8081. It verifies real login, the existing dashboard entry, generation, history after reload, prior snapshot retention, a browser PDF download and matching SHA-256, mobile overflow, another merchant's 404 and anonymous 401. No AI request is made. PDF, desktop/mobile/empty screenshots and non-secret verification metadata are retained in ignored `test-results/`. Browser traces are disabled to avoid recording bearer headers.

On Windows, use `npm.cmd` if the local PowerShell execution policy blocks `npm.ps1`.

### Passport API returns 404 after updating the backend

Restart the existing Spring Boot instance after a backend merge. Compiling or testing new controllers does not reload a process that was already running. Stop it in its original terminal and run `.\mvnw.cmd spring-boot:run` again from `backend/`, retaining its existing DB/JWT environment. Do not change the JWT secret just to restart the server.

A 404 on `POST /api/financial-passports` or the history collection means the passport API is unavailable on the backend being contacted; it does not mean an individual passport is missing. A 404 on `GET /api/financial-passports/{id}/pdf` remains the neutral response for a foreign/missing passport or missing stored PDF. The opt-in browser test's isolated backend on port 18081 does not update another backend already running on 8081.
