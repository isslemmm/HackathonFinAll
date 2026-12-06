# Financial Passport frontend integration

Implemented on `feat/fullstack-mizan-integration`, starting from merge commit `2fa9965cb2c8e118903d8e0fa12357efc8492891`. The backend merge is preserved. The final frontend commit hash is supplied with delivery and is available through `git log -1`.

## Files and entry point

| Files (relative to this directory) | Change |
| --- | --- |
| src/app/core/financial-passport.models.ts | New typed Java DTO/FinancialSummary contracts; permits incomplete legacy snapshot metrics. |
| src/app/core/financial-passport.service.ts | New generation, history and Blob HTTP calls, safe filenames, temporary download URLs and sanitized errors. |
| src/app/pages/financial-passport/financial-passport.ts, .html, .css | New authenticated period form, generated summary, immutable history and download UI. |
| src/app/core/financial-passport.spec.ts | New Angular regression coverage using the real guard, interceptor, router, HTTP testing controller and rendered components. |
| src/app/pages/dashboard/dashboard.html | Activates the exact existing passport entry as a link; dashboard charts/totals remain unchanged. |
| src/app/app.routes.ts, src/app/app.routes.server.ts | Lazy `/financial-passport` route with authGuard; client rendering prevents authenticated data prerendering. |
| e2e/financial-passport.spec.ts, playwright.config.ts | Opt-in real Chromium/MariaDB browser workflow with screenshot/PDF evidence. |
| package.json, package-lock.json, .gitignore | Development-only Playwright 1.65.2, browser-test command and ignored test artifacts. |
| README.md and ../../backend/FINANCIAL_PASSPORT_RENDERER.md | Updated feature, runtime and isolated verification documentation. |

The existing cream/forest/burgundy/gold CSS variables, cards, buttons, typography, responsive layout, TND pipe, auth guard and JWT interceptor are reused. The horizontal navigation is unchanged; a breadcrumb identifies the passport route and links back to the dashboard. No UI framework or production PDF library was added. Saisie, Transactions, Monitor, Assistant, auth and financial calculation code are unchanged.

## Contracts and behavior

- `POST /api/financial-passports` sends only ISO `periodStart` and `periodEnd`. Both are required, calendar-valid and inclusive; equal dates are accepted and reversed periods rejected. No additional date-range limit is imposed. Duplicate submissions are blocked while generating.
- The generation/history DTO contains `id`, period dates, `generatedAt`, `engineVersion`, `pdfSha256`, `metrics` and `downloadUrl`. The page shows only returned values. Integer millimes pass through the existing TND formatter once. Unsafe or missing historical values show a dash. Net recorded flow is never presented as profit or available cash. Backend LocalDateTime is displayed as Tunis wall-clock time without applying the browser's timezone.
- `GET /api/financial-passports` loads merchant history. Records are ordered by descending generatedAt, with descending ID for ties. Successful generation inserts the confirmed snapshot locally and refetches history; old entries remain. A failed refresh does not discard the confirmed document or previously loaded history. Empty history is distinct from loading/error and offers a focus action for the period form.
- `GET /api/financial-passports/{id}/pdf` uses the known same-origin route and existing bearer interceptor, not browser navigation or arbitrary returned URLs. A nonempty application/pdf Blob is required. Content-Disposition supports plain and UTF-8 filenames with a safe fallback. A temporary anchor downloads the Blob, then its object URL is revoked after one second. Errors restore the button.
- Initial history loading, generation progress/success/failure, downloading, invalid dates, empty history, 401/403/404, network/server failures and renderer-unavailable 503 have explicit states. Raw backend messages, stack traces, paths and installation commands are not shown. A 401 uses existing session rejection/navigation; changing merchant cancels pending requests and clears dates, summaries and history. The client supplies no business ID.

## Verification performed

- `npm.cmd ci`: passed, including the final lockfile; audit reported no vulnerabilities. The original running dev server was temporarily stopped to release esbuild and restarted after verification.
- `npm.cmd run build`: production build passed, including lazy client/server passport bundles and unchanged public prerender routes.
- `npm.cmd test -- --watch=false`: all 47 tests passed across four files, including the pre-existing authentication, transaction confirmation, Monitor and Assistant tests.
- Opt-in `npm.cmd run test:e2e:passport`: one real browser workflow passed. Angular ran on localhost:4200; a separate Spring Boot instance used port 18081 and the existing isolated `mizan_m4_demo_01` database. A test-only browser transport proxy forwarded the configured API URL to this real backend, without mock responses or production config changes. The user's backend on 8081 and main mizan data were not modified.
- The browser authenticated the demo merchant, clicked the original dashboard entry, generated passport IDs 3 and 4, retained both earlier IDs 1 and 2, verified history after reload, and downloaded the actual PDF through the UI. Another newly registered fictional merchant had empty history and received 404 for the first merchant's PDF; anonymous download returned 401. No AI request was made and no browser page error occurred. Mobile viewport 390px had no horizontal overflow. Desktop, mobile and empty screenshots were visually inspected.
- The download was 139,357 bytes, had a PDF signature and SHA-256 `34b7095c703520fda154de085e9e6994a917d70f6b729a1d88161841debcdee7`, matching the server response. PDFBox parsed four pages and verified the merchant, 1 September 2025 to 30 April 2026 period, all four sections, 5,210.000 TND revenue, 3,390.000 TND expenses and 1,820.000 TND recorded net flow from 45 MariaDB fixture transactions. All four rendered pages were inspected for clipping, French text, bars/tables and formatting.

Evidence is retained under ignored `test-results/.../artifacts/` and copied to `../../backend/target/frontend-passport-e2e/` (PDF, screenshots, rendered PDF pages, extracted text and non-secret verification JSON). No real merchant fixture or credential was committed. The separate test backend was stopped; the normal Angular dev server was restored.

## Limits

Live Monitor/Advisor/Groq calls were not repeated in this frontend task; their contracts and implementation are unchanged, and their existing Angular tests passed. Renderer installation-failure states were tested with HTTP fixtures; the real browser test used installed Chromium. Production still needs compatible installed Chromium and configured persistent PDF storage. MariaDB 10.4 remains below Hibernate's stated supported floor, as documented in the earlier backend integration. No backend Java, schema, financial engine or renderer code changed, so Maven tests were not rerun for this frontend-only implementation.
