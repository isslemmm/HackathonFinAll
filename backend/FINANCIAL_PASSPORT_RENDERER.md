# Financial Passport PDF renderer

The passport renderer uses a local Thymeleaf template and CSS, printed by Playwright Java's managed headless Chromium. The HTML, CSS, bars, and tables are generated in-process from the existing `FinancialSummary`; no browser navigation or third-party API is used during PDF generation.

## Install the browser once

From `backend/`, with network access, install the headless shell matching the Playwright version in `pom.xml`:

```powershell
.\mvnw.cmd exec:java "-Dexec.mainClass=com.microsoft.playwright.CLI" "-Dexec.args=install chromium --only-shell"
```

For Linux, install Chromium and its system libraries on the deployment image before starting the service:

```bash
./mvnw exec:java -Dexec.mainClass=com.microsoft.playwright.CLI "-Dexec.args=install --with-deps chromium --only-shell"
```

The Chromium cache is user-scoped by default. Set `MIZAN_CHROMIUM_PATH` (mapped to `mizan.pdf.chromium-path`) to an executable path when the deployment manages its own compatible Chromium binary. Keep the browser version aligned with Playwright 1.65.2.

## Runtime characteristics

- Application startup does not launch Chromium. The browser starts lazily on the first passport request and remains open for subsequent renders.
- Once the Playwright driver and compatible browser are installed, PDF generation works offline. The HTML and CSS are inlined, charts are local CSS, and fonts come from the host's installed fonts.
- The Playwright Maven driver bundle downloaded for this build is about 230 MB; the Chromium headless shell installer downloaded about 124 MiB on Windows. The packaged application therefore grows substantially, and the first PDF request pays the browser startup cost. On Linux, install the matching Linux browser and required system libraries separately.
- The service serializes rendering through one shared browser instance. This keeps the browser footprint bounded and avoids unsafe concurrent Playwright calls.
- Runtime initialization sets `PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1`. Installation is an explicit deployment step; requests never install browsers. A missing browser returns HTTP 503 with installation instructions, without preventing authentication, ledger or AI requests.
- Each rendering context is offline and aborts network requests. Merchant text is escaped by Thymeleaf; templates and CSS remain local classpath resources.
- Generation timestamps use Africa/Tunis. Monetary values are integer millimes, formatted with three TND decimals. Calendar-month comparisons use preceding full months (including February); custom periods use the same inclusive day count. Percentage changes need a positive baseline.
- Provenance is the stored DECLAREE/JUSTIFIEE label. It is distinct from the AI context's count of transactions with linked evidence; neither establishes document authenticity. Empty months mean no recorded entries, not verified inactivity. Net flow does not establish profit or available cash.

## API and ownership

`POST /api/financial-passports` accepts `periodStart` and `periodEnd` and returns HTTP 201 with persisted metrics, SHA-256 and a download URL. `GET /api/financial-passports` lists the authenticated merchant's snapshots. `GET /api/financial-passports/{profileId}/pdf` returns `application/pdf` with attachment headers, or 404 for a foreign/missing profile. All three routes require a valid bearer JWT; the subject selects the user and the server resolves that user's business. Client business IDs and `X-Merchant-Id` cannot select another ledger. Physical storage paths are omitted from API responses.

Existing `/api/auth`, `/api/transactions`, `/api/dashboard`, and `/api/ai` contracts remain available. Angular's existing dashboard passport entry opens the authenticated `/financial-passport` page with period selection, generation, returned metrics, immutable history and JWT-authenticated Blob downloads. See the [frontend instructions](../frontend/mizan-frontend/README.md#financial-passport).

## Validate

```powershell
.\mvnw.cmd test
$env:DB_USER='root'; $env:DB_PASSWORD=''; .\mvnw.cmd '-Dmizan.demo.url=jdbc:mariadb://127.0.0.1:3306/mizan_m4_demo_01' '-Dtest=M4DemoFinancialPassportPdfIT' test
```

The MariaDB test writes generated PDF profiles/files only in the configured M4 demo schema and test storage path. It renders PNG previews under `target/` for visual review.
