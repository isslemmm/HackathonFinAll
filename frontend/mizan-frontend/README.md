# MIZAN Angular

The existing MIZAN pages use Angular 22 and the API at `http://localhost:8081`. The API origin is defined in [config.ts](src/app/core/config.ts). Use Node.js 22.22.3 or later on the 22.x line, Node.js 24.15 or later on the 24.x line, or Node.js 26, with the npm version declared in `package.json`.

## Run locally

1. Run the Spring Boot and FastAPI services using the [backend integration instructions](../../ai-service/README.md#spring-boot-merchant-api). Spring Boot needs the MariaDB datasource and a locally configured `JWT_SECRET`. FastAPI listens on loopback.
2. From this directory, run `npm ci` and `npm start`.
3. Open `http://localhost:4200`. This origin matches the backend CORS configuration.

Create a merchant in **Inscription** or sign in with an existing account. Registration creates the user and business through Spring Boot and opens the dashboard with the JWT from that response. **Saisie** opens the editable transaction draft. Select a category, enter an amount in TND, and confirm. The transaction list reloads from Spring Boot after confirmation. Acknowledged rows are removed from the draft as they are saved. If the outcome of a request is unclear, consult the ledger before re-entering the affected transaction.

Open **Monitor** in the authenticated top navigation, select a reporting month, and review the recorded figures and findings. Open **Assistant** to discuss a month and run financial scenarios. It keeps up to six prior conversation turns for the active month in memory. Both pages default to the previous completed month and use the merchant ledger assembled by Spring Boot.

Transaction entry is manual. The Financial Advisor answers questions about recorded transactions, and the financial passport remains unavailable until its backend service is activated.

## Build and test

```bash
npm run build
npm test -- --watch=false
```

The tests verify JWT request scoping, registration, response mapping, exact millime conversion, and confirmation behavior for repeated clicks and failed writes.
