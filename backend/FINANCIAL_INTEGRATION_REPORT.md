# Financial engine and passport integration - 6 December 2026

## Git provenance and scope

- Target: `feat/fullstack-mizan-integration`, initially `be0fba31c7073b49c59703f6f06f29765ef28e91`.
- Incoming: `origin/financial-engine`, `cacaf43bc29f6b101584d840fea1b6d09ef17505`.
- `git fetch origin` and `git ls-remote --heads origin` confirmed that no local or remote `financial-analysis` ref exists. `financial-engine` contains the exact described M4 implementation, including Playwright 1.65.2. This verified ref was integrated.
- The initial working tree was clean, no merge/rebase was active, and the target matched its upstream (no local unpushed commits). The incoming ref is remote-only in this checkout; another developer's unpublished work cannot be assessed.
- Backup: `backup/pre-financial-analysis-integration` at the original target hash.
- Strategy: `git merge --no-ff --no-commit origin/financial-engine`, intentional reconciliation, validation, then a merge commit. No backend directory replacement, automatic ours/theirs selection, reset, clean, push, or main-branch modification.
- Final merge commit: use the hash supplied with the delivery report, or `git rev-parse HEAD` immediately after this integration. A commit cannot contain its own hash.

## Functional inventory and reconciliation

| Classification | Implementation retained |
| --- | --- |
| Current-only | FastAPI service and Python tests; AI context, loopback client and Monitor/Advisor controllers; JWT merchant identity helper; enhanced JWT issuer validation; transaction DTO/category validation; dashboard millime response; complete Angular application and API contracts. |
| Incoming-only | Deterministic Financial Engine with category/provenance/monthly aggregates and adjacent-period comparisons; immutable FinancialSummary; passport generation/history/download API and DTOs; local PDF renderer; transactional snapshot persistence; filesystem storage, hash and rollback cleanup; Jackson date configuration; templates/CSS; demo schema/seed/PDF infrastructure and tests. |
| Shared | Existing users, businesses, transactions and financial profiles, repositories, security, Maven configuration, properties and JSON tests. Incoming lifecycle callbacks and profile query/parser were added; all current ledger queries, security checks, API DTOs and AI properties remain. |

Git reported one conflict: `src/main/resources/application.properties`. Both AI environment mappings and passport storage/Chromium mappings were retained. MariaDB `ddl-auto=validate`, JWT secret requirements and server port remain unchanged.

Important overlap review found no source deletions relative to either backend tip. The original AuthController, TransactionController, DashboardController, FinancialAiController, MerchantIdentity, JwtService, FinancialContext, FinancialContextService, FinancialAiClient and TransactionRepository remain unchanged from the target. SecurityConfig only additionally exposes Content-Disposition for browser downloads. Existing evidence/sharing entities and repositories remain.

Additional integration corrections:

- Full calendar-month comparisons now start on the preceding month's first day, including February and leap years. Custom periods compare equal inclusive day counts; the incoming partial-period regression expectation was corrected accordingly. The special eight-month passport's last-four versus first-four comparison is preserved.
- Financial Engine rejects non-TND rows and retains exact millime arithmetic/overflow checks. Absolute changes and directions remain; percentage changes use a positive baseline, matching AI comparability rules for denominators.
- Passport timestamps use Africa/Tunis. Labels explicitly distinguish recorded net flow from accounting profit or an available balance, provenance labels from evidence presence, and empty months from verified inactivity. All four report sections, monthly tables, bars, categories and provenance metrics remain.
- Playwright remains lazy, shared and serialized with shutdown cleanup. Runtime sets PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1, checks an explicit executable before creating Playwright, and closes resources on launch failure. Each rendering page is offline and aborts network requests. Missing Chromium returns a sanitized HTTP 503 with installation instructions; other failures retain generic errors.
- Demo script now defaults to this repository's SQL rather than a teammate's absolute path. Default local passport storage is gitignored.
- H2 regression tests model MariaDB JSON's text storage using a test-only CLOB column. Production keeps its existing MariaDB LONGVARCHAR/JSON mapping. No production schema change was made to accommodate H2.

## Added and modified components

New production classes: JacksonConfig; FinancialPassportController; ApiErrorResponse; FinancialPassportGenerationRequest; FinancialPassportGenerationResponse; FinancialPassportHistoryResponse; FinancialSummary; FinancialEngineService; FinancialPassportGenerationService; FinancialPassportPdfService (including its renderer-unavailable exception); FinancialPassportStorage; FileSystemFinancialPassportStorage.

Existing production classes modified: Business and User gain creation-time callbacks; Transaction gains application-side creation-time initialization; FinancialProfile gains metrics-map parsing; FinancialProfileRepository gains an ownership-scoped lookup; SecurityConfig exposes Content-Disposition. Existing Java signatures used by Angular and the AI service are retained.

Resources/infrastructure added: `templates/financial-passport.html`, `pdf/financial-passport.css`, renderer documentation, demo documentation and seed script. All incoming test classes and existing tests are retained. Existing FinancialAiIntegrationTest now also checks registration/login, transaction persistence, dashboard totals, real PDF history/download, distinct user/business IDs, ownership, invalid/expired/wrong-issuer JWTs, and agreement of persisted summary/context totals.

Maven preserves Spring Boot 4.2.0, Java release 17, WebMVC, Security/OAuth2 JWT, Validation, JPA, MariaDB, H2, Lombok and tests. Incoming additions retained: Boot-managed Thymeleaf and Jackson JSR-310, Playwright 1.65.2, PDFBox 3.0.5, exec-maven-plugin 3.5.1. PDFBox remains a runtime dependency because generation validates actual PDFs. Jackson 2 passport serialization and Boot's Jackson 3 AI HTTP contract coexist and were exercised together. Tests ran on installed JDK 25.0.1 with Java 17 compilation target.

## API inventory

| Method | Route | Contract and ownership |
| --- | --- | --- |
| POST | /api/auth/register | Public validated merchant registration; creates the associated business and returns JWT/user/business DTO. |
| POST | /api/auth/login | Public credential authentication; existing response retained. |
| POST | /api/transactions | JWT user resolves business; validates and persists transaction; existing DTO retained. |
| GET | /api/transactions | Active transactions of the JWT user's business only. |
| GET | /api/dashboard | Lifetime revenue, expenses and net flow in millimes; existing DTO retained. |
| POST | /api/ai/monitor/analyze | Existing month/history/language/insight options; server-side scoped persisted context; same FastAPI contract. |
| POST | /api/ai/advisor/ask | Existing question/history/scenario options; same deterministic simulation and evidence contract. |
| POST | /api/financial-passports | Inclusive periodStart/periodEnd; server resolves business; HTTP 201 metrics/hash/download URL. |
| GET | /api/financial-passports | Own persisted snapshots, dates, version, hash and metrics; no physical paths. |
| GET | /api/financial-passports/{profileId}/pdf | Ownership-scoped lookup; application/pdf and attachment filename; foreign or absent profile returns 404. |

There are no route collisions. The initial target has no separate business CRUD controller: business creation is part of registration. No nonexistent management API was claimed or introduced. Angular's existing dashboard passport button is disabled and has no passport service/download wiring; the UI was left unchanged as requested. All frontend and ai-service files are unchanged from the original target.

## Financial models and database

FinancialContext and FinancialSummary share active, business-scoped transaction inputs, integer millimes (1,000 = 1 TND), REVENUE/EXPENSE types and inclusive LocalDate bounds. Each database row is counted once, while separately stored matching transactions remain distinct. Evidence joins use existence checks in AI, so multiple documents never multiply amounts or counts. Cross-model totals/counts were compared against the same persisted period in H2 and MariaDB.

The models intentionally remain distinct. AI defaults to the preceding closed calendar month in Africa/Tunis, caps the current month at today and marks it partial, omits empty historical months, normalizes known category aliases, and counts transactions with linked evidence. Passport accepts explicit inclusive windows, keeps raw categories and stored provenance labels, represents months without entries as zero recorded totals, and stores immutable historical snapshots. These empty periods do not establish business completeness. Snapshot comparisons describe recorded arithmetic and do not inherit AI's stricter insight eligibility rules. No balance, accounting profit, credit score or fictional live metric was introduced. PDF rendering calls neither FastAPI nor Groq.

No new production table, column, constraint, index or migration is required. The incoming implementation reuses the existing six-table schema, including financial_profiles, its business foreign key, and idx_tx_business_date. Production remains validate-only. The main `mizan` database was never a test target and no real records were replaced. Only two isolated schemas were created non-destructively from the reviewed repository SQL: `mizan_m4_demo_01` (fictional M4 fixture) and `mizan_m4_demo_gateway_20261206` (fictional end-to-end gateway fixture). They are retained for inspection; no DROP/DELETE/TRUNCATE cleanup was performed.

MariaDB 10.4.32 schema validation, queries, registration, persistence, summary aggregation, profile JSON readback and PDF workflows actually passed. Hibernate still warns that its supported minimum is MariaDB 10.6. These tests establish the exercised operations on this installation, not full support for every Hibernate feature on 10.4. No server upgrade or dependency downgrade was attempted.

## Verification evidence

| Check actually executed | Final result | Retained evidence |
| --- | --- | --- |
| backend: .\\mvnw.cmd test | 56 passed, 0 failures/errors/skips | target/integration-unit-tests.log |
| ai-service: .venv/Scripts/python.exe -m pytest -q | 89 passed, 2 skipped (opt-in live Groq/Gemini probes) | Terminal test output |
| M4DemoSchemaProvisionIT, demo schema | 1 passed | target/demo-schema-test.log |
| M4DemoDataSeedIT, demo schema | 1 passed; exact 45-row, monthly/category/provenance/comparison totals and sentinel isolation | target/demo-seed-test.log |
| M4DemoFinancialPassportPdfIT, demo schema | 1 passed; real engine, storage, API generation/history/download, SHA-256, ownership, PDF parsing and previews | target/demo-pdf-test.log |
| M4DemoSchemaProvisionIT, separate gateway schema | 1 passed | target/gateway-schema-test.log |
| FinancialAiIntegrationTest with real MariaDB and loopback FastAPI, LLM_PROVIDER=none | 6 passed, 1 intentionally skipped (stub-only upstream-error injection); 0 failures/errors | target/mariadb-fastapi-workflows.log |
| PowerShell seed script parsing/default SQL path | Passed | Parser and Resolve-Path output |
| Whitespace/conflict/source preservation review | Passed before commit | Git diff checks and inventories below |

The default suite uses a loopback HTTP stub for AI transport fault injection. Its real-provider variation actually ran FastAPI on 127.0.0.1:18000 with deterministic interpretation, querying MariaDB context through Spring Boot. Workflow A (register/login/business/transactions/dashboard), B (Monitor), C (Advisor with a 15% revenue-decrease scenario), and D (passport generation/history/download) passed on the isolated MariaDB schema. The temporary FastAPI process was stopped after validation. Groq and Gemini live calls were not executed; provider parsing, fallback, privacy, evidence validation and scenario logic are covered by the Python suite with mocks. No live-provider success is claimed.

PDF artifact: `target/m4-demo-financial-passport.pdf`; previews: `target/m4-demo-pdf-page-1.png` through `-4.png`. All four actual MariaDB-generated pages were visually inspected: French glyphs, three-decimal TND values, eight monthly bars/table rows, category/provenance tables, comparisons, methodology and footers are legible, with no blank or clipped sections. The PDF parser asserted exactly four pages, required section text and financial amounts. It shows 5,210.000 TND revenue, 3,390.000 TND expenses, 1,820.000 TND net recorded flow, 45 transactions (18 revenue / 27 expense), and comparison changes of 36.82%, 32.99% and 44.30%. The 180-category continuation test also passed without omitting rows. Unit PDF/previews and isolated generated storage are retained under ignored target/.

Early regression iterations exposed extra PDF pagination after expanding explanatory text, a line-break-sensitive text assertion, an incorrect newly added provenance expectation, and H2's native JSON quoting on history readback. The final text fits four pages, the expectation reflects the deliberately different label/evidence rows, and H2 now models MariaDB text binding. All final checks above passed; failed intermediate runs were not counted as successes.

Known limits: Angular passport wiring remains absent; live Groq/Gemini are unverified; MariaDB 10.4 remains below Hibernate's supported floor; installed compatible Chromium is required in each deployment environment. No unresolved compilation, API, calculation, ownership or PDF failure remains in the exercised workflows. Automated tests cannot prove every possible runtime input or 100% production behavior.

## Source preservation audit

The following inventories compare normalized working files against each recorded tip. No significant component was deleted or consolidated. Unchanged means identical source content after line-ending normalization; modified means the compatible behavior was reconciled as described above.


### Incoming changed components

| Path (relative to backend/) | Disposition |
| --- | --- |
| `FINANCIAL_PASSPORT_RENDERER.md` | Integrated with modifications |
| `demo-data/README-M4.md` | Integrated with modifications |
| `demo-data/seed-m4-demo.ps1` | Integrated with modifications |
| `pom.xml` | Preserved unchanged |
| `src/main/java/tn/mizan/backend/config/JacksonConfig.java` | Preserved unchanged |
| `src/main/java/tn/mizan/backend/controller/FinancialPassportController.java` | Integrated with modifications |
| `src/main/java/tn/mizan/backend/dto/ApiErrorResponse.java` | Preserved unchanged |
| `src/main/java/tn/mizan/backend/dto/FinancialPassportGenerationRequest.java` | Preserved unchanged |
| `src/main/java/tn/mizan/backend/dto/FinancialPassportGenerationResponse.java` | Preserved unchanged |
| `src/main/java/tn/mizan/backend/dto/FinancialPassportHistoryResponse.java` | Preserved unchanged |
| `src/main/java/tn/mizan/backend/dto/FinancialSummary.java` | Preserved unchanged |
| `src/main/java/tn/mizan/backend/entity/Business.java` | Preserved unchanged |
| `src/main/java/tn/mizan/backend/entity/FinancialProfile.java` | Preserved unchanged |
| `src/main/java/tn/mizan/backend/entity/Transaction.java` | Preserved unchanged |
| `src/main/java/tn/mizan/backend/entity/User.java` | Preserved unchanged |
| `src/main/java/tn/mizan/backend/repository/FinancialProfileRepository.java` | Preserved unchanged |
| `src/main/java/tn/mizan/backend/service/FileSystemFinancialPassportStorage.java` | Preserved unchanged |
| `src/main/java/tn/mizan/backend/service/FinancialEngineService.java` | Integrated with modifications |
| `src/main/java/tn/mizan/backend/service/FinancialPassportGenerationService.java` | Integrated with modifications |
| `src/main/java/tn/mizan/backend/service/FinancialPassportPdfService.java` | Integrated with modifications |
| `src/main/java/tn/mizan/backend/service/FinancialPassportStorage.java` | Preserved unchanged |
| `src/main/resources/application.properties` | Integrated with modifications |
| `src/main/resources/pdf/financial-passport.css` | Preserved unchanged |
| `src/main/resources/templates/financial-passport.html` | Integrated with modifications |
| `src/test/java/tn/mizan/backend/FinancialEngineServiceTest.java` | Integrated with modifications |
| `src/test/java/tn/mizan/backend/FinancialPassportControllerTest.java` | Integrated with modifications |
| `src/test/java/tn/mizan/backend/FinancialPassportGenerationServiceTest.java` | Preserved unchanged |
| `src/test/java/tn/mizan/backend/FinancialPassportPdfServiceTest.java` | Integrated with modifications |
| `src/test/java/tn/mizan/backend/FinancialProfileJsonTest.java` | Preserved unchanged |
| `src/test/java/tn/mizan/backend/M4DemoDataSeedIT.java` | Preserved unchanged |
| `src/test/java/tn/mizan/backend/M4DemoFinancialPassportPdfIT.java` | Preserved unchanged |
| `src/test/java/tn/mizan/backend/M4DemoSchemaProvisionIT.java` | Preserved unchanged |

### Original backend components

| Path (relative to backend/) | Disposition |
| --- | --- |
| `.gitattributes` | Preserved unchanged |
| `.gitignore` | Integrated with modifications |
| `.mvn/wrapper/maven-wrapper.properties` | Preserved unchanged |
| `mvnw` | Preserved unchanged |
| `mvnw.cmd` | Preserved unchanged |
| `pom.xml` | Integrated with modifications |
| `src/main/java/tn/mizan/backend/MizanBackendApplication.java` | Preserved unchanged |
| `src/main/java/tn/mizan/backend/config/SecurityConfig.java` | Integrated with modifications |
| `src/main/java/tn/mizan/backend/controller/AuthController.java` | Preserved unchanged |
| `src/main/java/tn/mizan/backend/controller/DashboardController.java` | Preserved unchanged |
| `src/main/java/tn/mizan/backend/controller/FinancialAiController.java` | Preserved unchanged |
| `src/main/java/tn/mizan/backend/controller/TransactionController.java` | Preserved unchanged |
| `src/main/java/tn/mizan/backend/entity/Business.java` | Integrated with modifications |
| `src/main/java/tn/mizan/backend/entity/Evidence.java` | Preserved unchanged |
| `src/main/java/tn/mizan/backend/entity/FinancialProfile.java` | Integrated with modifications |
| `src/main/java/tn/mizan/backend/entity/SharingConsent.java` | Preserved unchanged |
| `src/main/java/tn/mizan/backend/entity/Transaction.java` | Integrated with modifications |
| `src/main/java/tn/mizan/backend/entity/User.java` | Integrated with modifications |
| `src/main/java/tn/mizan/backend/financial/FinancialAiClient.java` | Preserved unchanged |
| `src/main/java/tn/mizan/backend/financial/FinancialContext.java` | Preserved unchanged |
| `src/main/java/tn/mizan/backend/financial/FinancialContextService.java` | Preserved unchanged |
| `src/main/java/tn/mizan/backend/repository/BusinessRepository.java` | Preserved unchanged |
| `src/main/java/tn/mizan/backend/repository/EvidenceRepository.java` | Preserved unchanged |
| `src/main/java/tn/mizan/backend/repository/FinancialProfileRepository.java` | Integrated with modifications |
| `src/main/java/tn/mizan/backend/repository/SharingConsentRepository.java` | Preserved unchanged |
| `src/main/java/tn/mizan/backend/repository/TransactionRepository.java` | Preserved unchanged |
| `src/main/java/tn/mizan/backend/repository/UserRepository.java` | Preserved unchanged |
| `src/main/java/tn/mizan/backend/security/JwtService.java` | Preserved unchanged |
| `src/main/java/tn/mizan/backend/security/MerchantIdentity.java` | Preserved unchanged |
| `src/main/resources/application.properties` | Integrated with modifications |
| `src/test/java/tn/mizan/backend/FinancialAiIntegrationTest.java` | Integrated with modifications |
| `src/test/java/tn/mizan/backend/FinancialProfileJsonTest.java` | Integrated with modifications |
| `src/test/java/tn/mizan/backend/MizanBackendApplicationTests.java` | Preserved unchanged |
| `src/test/resources/application.properties` | Preserved unchanged |
