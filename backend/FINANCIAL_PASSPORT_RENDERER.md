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

## Validate

```powershell
.\mvnw.cmd test
$env:DB_USER='root'; $env:DB_PASSWORD=''; .\mvnw.cmd '-Dmizan.demo.url=jdbc:mariadb://127.0.0.1:3306/mizan_m4_demo_01' '-Dtest=M4DemoFinancialPassportPdfIT' test
```

The MariaDB test writes generated PDF profiles/files only in the configured M4 demo schema and test storage path. It renders PNG previews under `target/` for visual review.
