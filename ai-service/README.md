# MIZAN AI service

FastAPI provides on-demand financial diagnostics for MIZAN. The Monitor prioritizes dashboard findings. The Advisor selects relevant evidence for a merchant’s question and can run a hypothetical scenario. Both use the same read-only analytics prototype and response composer. The composer uses localized labels, comparison periods, and figures rendered from deterministic evidence.

```text
Angular → Spring Boot → loopback FastAPI Monitor / Advisor
             ↕                       ↓
          MariaDB            validated financial context
                                     ↓
                         deterministic evidence and patterns
                                     ↓
                      Groq or Gemini interpretation selection
                                     ↓
                      validated facts, hypotheses and actions
```

Spring Boot owns authentication, merchant authorization, database access and authoritative financial calculations. The Python prototype works on caller-supplied aggregates and observations. Run development and provider checks with fictional data.

## Setup and run

Use Python 3.11 or newer. From the repository root:

```bash
cd ai-service
python3 -m venv .venv
source .venv/bin/activate
python -m pip install -r requirements.txt
uvicorn app.main:app --host 127.0.0.1 --port 8000 --no-proxy-headers
```

Dependencies are FastAPI, Pydantic, Uvicorn, HTTPX, Pytest, python-dotenv and Google’s `google-genai` SDK. Groq uses the existing HTTPX client against Groq’s official OpenAI-compatible Chat Completions endpoint.

| Setting | Behavior |
| --- | --- |
| `LLM_PROVIDER` | Defaults to `groq`. Set `gemini` to select Gemini or `none` for deterministic mode. |
| `GROQ_API_KEY` | Set the Groq key in the ignored `ai-service/.env` or the process environment. |
| `GROQ_MODEL` | Defaults to `openai/gpt-oss-120b`. |
| `GEMINI_API_KEY` | Required only when selecting Gemini. |
| `GEMINI_MODEL` | Defaults to `gemini-3.8-flash`. |
| `LLM_TIMEOUT_SECONDS` | Defaults to 25 seconds, with accepted values from 1 to 60. For Groq this is the total budget per interpretation, including retries. For Gemini it sets the per-attempt limit and the total budget is the greater of this setting and 20 seconds. |
| `GEMINI_TIMEOUT_SECONDS` | Legacy Gemini timeout used when `LLM_TIMEOUT_SECONDS` is unset. |
| `MIZAN_PATTERN_THRESHOLDS` | Optional JSON object with overrides for the thresholds below. An invalid override returns 503 from the internal endpoints. |

Use [the environment example](.env.example) as a reference for your local `.env`. Process environment variables override local values. The internal endpoints accept loopback connections without a service token. Run Spring Boot on the same host as FastAPI, keep proxy headers disabled, and keep the internal routes off public proxies. Spring Boot must authorize each merchant and build the context from their records before calling FastAPI. Include the upstream time budget when setting the Gemini timeout.

Groq documents strict schema-constrained output for GPT-OSS 120B and 20B. MIZAN sends a compact schema with required fields and nullable wording, then validates the result against the application’s Pydantic contract and verifies each evidence reference. Other configured Groq models use JSON Object mode and must support it. The service keeps the selected model and provider on failure, with deterministic fallback. [Groq structured outputs](https://console.groq.com/docs/structured-outputs) · [GPT-OSS 120B](https://console.groq.com/docs/model/openai/gpt-oss-120b)

Google documents structured JSON generation for Gemini 3.8 Flash. [Gemini 3.8 Flash](https://aistudio.google.com/docs/models/gemini-3.8-flash), [Structured output](https://aistudio.google.com/docs/structured-output), [Python SDK](https://googleapis.github.io/python-genai/).

## API and examples

`GET /healthz` returns HTTP 200 and `{"status":"ok","service":"mizan-ai"}` without authentication. FastAPI serves the full OpenAPI contract at `/openapi.json`.

Both internal requests include a `context` object. Use `TND`, integer millimes with 1 TND equal to 1,000 millimes, and inclusive dates in `YYYY-MM-DD` format. The context contains:

- `business.activity_type` and `current`, including `period.start`, `period.end`, `period.cadence`, recorded `revenue_millimes`, `expenses_millimes`, and `coverage` (`complete`, `partial` or `unknown`).
- Optional `expense_breakdown` keyed by category code, `transaction_count`, `justified_count`, and `longest_recording_gap_days`. An omitted field means the information is unavailable. Explicit zero is a value.
- Up to 24 non-overlapping `history` periods preceding current and up to 2,000 optional `transactions`. Supply date, direction, category and recorded amount for observations. Their counts and direction totals must fit the corresponding period aggregate.

### Proactive Monitor

`POST /internal/monitor/analyze` accepts `context`, optional `language` (`fr` by default or `en`) and `max_insights` (default three, maximum eleven). Overlapping cash-flow and expense-spike patterns share one dashboard slot. The response includes the full detected pattern list and global evidence alongside the prioritized insights, summary, limitations, and one top-level clarification and action when available.

```bash
curl --fail-with-body http://127.0.0.1:8000/internal/monitor/analyze \
  -H 'Content-Type: application/json' \
  --data-binary @fixtures/fictional_monitor_request.json
```

The fictional fixture shows revenue increasing by 200 TND and expenses increasing by 1,900 TND. Recorded net cash flow fell from 4,080 to 2,380 TND. Stock purchases increased by 1,700 TND, accounting for 89.47% of the expense increase. An unusual replenishment or higher unit prices are hypotheses. Purchase quantities, supplier prices and remaining inventory would help distinguish them.

### Interactive Advisor

`POST /internal/advisor/ask` accepts `context`, `question`, optional `language`, up to six `history` turns (`merchant` or `advisor`, 500 characters each), optional `previous_insight_id` and optional structured `scenario`. Supported goals include health and overview, cash flow and liquidity planning, sales and costs, inventory decisions, supplier investigation, equipment evaluation, financing preparation, and missing-data review. A short follow-up can reuse a matching insight or the last merchant topic. History can guide intent, and verified evidence always comes from the financial context.

```bash
jq '{context, language, question: "Why did my cash flow deteriorate this month?"}' \
  fixtures/fictional_monitor_request.json |
  curl --fail-with-body http://127.0.0.1:8000/internal/advisor/ask \
    -H 'Content-Type: application/json' --data-binary @-
```

For a follow-up, send the prior merchant and Advisor messages in `history`. The service uses merchant turns locally to resolve supported references, such as a pronoun referring to revenue or a correction from stock to rent. It asks for clarification when the topic or the payment schedule is unclear. Stock and demand updates are returned in `user_declarations` as `USER_DECLARATION` statements without evidence IDs. They do not change the recorded figures. Raw messages remain outside provider requests.

The same request supports “What would happen if sales decreased by 15%?” Recorded baseline revenue of 8,100 TND becomes a simulated 6,885 TND. Expenses stay at 5,720 TND, so simulated net flow is 1,165 TND.

For unambiguous scenario input, send `scenario` with `target` (`revenue`, `expenses`, `expense_category`, or `one_time_expense`) and exactly one of signed `change_millimes` or `change_percent`. Category scenarios also require `category`. One-time expenses require a positive millime amount. For example, `{"target":"revenue","change_percent":"-15"}`. Percentage adjustments are rounded to the nearest millime, with ties rounded away from zero. Other recorded inputs stay fixed. A simulation describes a change to the reference period, with future results and available cash outside its scope.

For an equipment purchase, the Advisor can model the stated price as a single upfront payment. On the fictional reference period, a 2,000 DT purchase reduces the simulated net flow to 380 DT. The purchase decision still needs available balances, expected receipts and committed payments.

Advisor scenario responses use `observed_facts` for the recorded baseline, `user_assumptions` for `USER_ASSUMPTION` statements, and `simulated_results` for `SIMULATED_RESULT` statements. Each of these scenario statements links to its corresponding evidence through `evidence_refs`. The existing scenario evidence IDs and millime values are preserved. Spring Boot and Angular can render these groups separately.

Scenario calculations report `scenario.calculation_source: DETERMINISTIC` and make no provider request. The existing `generation_source: DETERMINISTIC_FALLBACK` value remains for compatibility. For the financial interpretation, `interpretation_status` distinguishes `NOT_REQUESTED` from `FALLBACK` when a requested provider interpretation was unavailable or rejected. `ACCEPTED` accompanies a validated provider interpretation used in the answer.

## Analyses and data sufficiency

- **Cash flow and revenue.** Current recorded totals, expenses as a share of revenue, absolute and percentage period changes, consecutive negative flows and revenue declines, revenue coefficient of variation and net-flow standard deviation.
- **Expense drivers.** Recorded category amounts, composition, recurrence, and signed contributions to a positive total expense increase. Categories can offset one another, so a contribution may exceed 100% or be negative. A category omitted from a period is treated as zero only when all the listed categories reconcile to the total. The residual reports change that cannot be allocated to comparable categories.
- **Observations and documentation.** Recorded and supported counts, document coverage, unallocated categories, longest recording gap, days without entries when observations reconcile, and groups with matching date, direction, amount and category. Matching entries remain in the input and require review. Supporting documents describe documentation coverage. Days without entries leave actual activity unknown.
- **Comparability.** Comparisons require adjacent periods of the same cadence with reported complete coverage and recorded activity. Weeks require seven days, custom periods require matching lengths, and months require full calendar months. A gap, partial period, unknown coverage or empty period breaks the series. Variability and recurring-category metrics require at least three periods. Percent changes require a positive preceding denominator. A missing measure is omitted.
- **Anomalies.** Period expense spikes use an upper-tail comparison with at least four prior adjacent comparable periods. Revenue changes use a two-sided comparison against the same history. Transaction anomalies compare same-direction, same-category observations to at least eight historical samples by default. Evidence reports the observed value, historical window, sample size, median, median absolute deviation (MAD) and method. A descriptive outlier merits review of the records and context.

These figures describe recorded flows. Profit requires accounting data, available cash requires balances and obligations, and financing decisions require lender criteria.

### Pattern criteria and threshold settings

The defaults are hackathon design choices. A missing required metric suppresses that finding, with inadequate period history reported explicitly.

| Pattern | Required evidence and default criteria | Interpretation |
| --- | --- | --- |
| `CASHFLOW_COMPRESSION` | Net flow falls by at least `material_change_millimes` (100,000) and recorded expenses increase across comparable periods. | Decomposition describes the mathematical contribution. |
| `REVENUE_EXPENSE_DIVERGENCE` | Recorded revenue declines while expenses increase by at least the material-change threshold. | Divergent directions warrant review of both components. |
| `EXPENSE_GROWTH_PRESSURE` | Expenses increase by at least the material threshold and their growth rate exceeds revenue growth by at least `growth_gap_points` (10 percentage points). | Both prior denominators must be positive. |
| `REVENUE_VOLATILITY` | Revenue coefficient of variation reaches `volatility_pct` (25%), or current revenue meets the two-sided historical outlier rule. | Irregular revenue has several possible explanations. |
| `PERSISTENT_NEGATIVE_CASHFLOW` | At least `negative_periods` (2) adjacent comparable periods end with recorded expenses exceeding revenue. | Liquidity depends on separate balance and obligation data. |
| `EXPENSE_SPIKE` | Current total expenses exceed the historical median and meet the anomaly threshold with `anomaly_periods` (4) prior comparable periods. | Category changes may help investigate the spike. |
| `UNUSUAL_TRANSACTION` | A current amount meets the two-sided anomaly rule against `anomaly_transactions` (8) same-category and same-direction observations. | Transaction observations may be a subset of the ledger. |
| `EXPENSE_CONCENTRATION` | A recorded category reaches `expense_concentration_pct` (60%) of total recorded expenses. | A large category may reflect normal operations. |
| `DOCUMENTATION_GAP` | Document coverage is below `documented_share_pct` (30%), a recording gap reaches `recording_gap_days` (3), unallocated expenses are positive, or possible duplicate groups exist. | Inspect which quality measures triggered the finding. |
| `INCOMPLETE_FINANCIAL_HISTORY` | Fewer than two recorded periods are comparable to current, including current where usable. | Cross-period conclusions need more input. |
| `RECURRING_COST_PRESSURE` | A positive category recurs in `recurring_periods` (3) or more comparable periods, reaches `recurring_share_pct` (30%) of current expenses, and total expenses rose materially or current net flow is negative. | Review obligations and timing before acting. |

Anomalies use the modified z-score `0.67448975 × deviation / MAD` with `mad_cutoff` defaulting to 3.5. For zero MAD and a positive median, the relative deviation cutoff is `relative_cutoff` (0.5). Zero median and MAD give insufficient reference scale. Prioritization is lexicographic by practical relevance, capped monetary magnitude bands, persistence, novelty, evidence quality, and a stable code tie-break.

## Reasoning, privacy and fallback

The engine detects changes, links comparable expense drivers, assembles the evidence, and selects plausible investigative hypotheses, missing information and conditional actions. Grocery and tailoring activity labels are recognized where applicable. For a grocery business, stock purchases are an operational category, and stock levels and purchase quantities still need confirmation.

The selected provider receives bounded evidence summaries, predefined activity/category labels and request-local aliases. For competing Advisor intents it can choose among supported goals using fixed semantic signals. Raw questions, conversation history, identifiers, descriptions, documents, dates and secrets stay out of the provider payload. The provider cites its option’s evidence aliases and can rephrase a related conditional hypothesis or question using bounded vocabulary. The service validates each selection, requires uncertainty markers on hypotheses, and replaces unsupported or numerical model wording with local text. The composer renders monetary amounts, percentages and comparisons from deterministic evidence.

The fallback uses the same evidence, diagnosis and conditional guidance. It handles missing keys, unsupported models, transport failures, rate limits, timeouts and invalid output. Transient failures get at most one retry after a jittered delay of 250–375 ms, subject to the total budget. A Groq failure falls back directly to deterministic mode without calling Gemini. The Advisor routes common French and English questions locally and validates and calculates scenarios deterministically.

An insight or Advisor answer reports `GROQ` or `GEMINI` when the selected provider’s response passed schema and evidence validation and informed the returned interpretation. A locally composed answer without an accepted interpretation reports `DETERMINISTIC_FALLBACK`, even if a provider was used only to classify intent. Use the Advisor’s `interpretation_status` to distinguish intentional local answers from interpretation fallback.

The `mizan.groq`, `mizan.gemini` and `mizan.llm` INFO loggers record the selected provider, model, stage, HTTP status when available, elapsed attempt time, retries and validation outcome. The events distinguish valid JSON from accepted evidence references and record fallback separately. Logs omit credentials, raw provider errors, questions and evidence contents.

## Spring Boot and Angular integration

Spring Boot should supply merchant-scoped coverage, period windows, recorded totals, category totals, document counts, derived recording gaps, and optionally observations that fit the aggregates. Align category IDs and definitions across periods. Provide consecutive periods at the requested cadence. Use a separate authorized data contract for balances, receivables and future obligations if those become available.

To replace the Python prototype calculations, expose the period comparison and streak results, revenue and flow variability, category shares and contributions, documentation and duplicate indicators, robust anomaly reference statistics, and fixed-input scenario results under the same `Evidence` contract. Retain the comparison periods, units, method, sample size, and stable reference IDs. Pattern detection and the interpretation provider consume that evidence contract.

Angular can render the Monitor’s ordered `insights` as cards. Join `evidence_refs` against response evidence; show the metric, period, category, raw value, unit and relevant limitations. Money is recorded in millimes; percentages and other Decimal quantities can appear as JSON strings to preserve precision. Display `observed_facts`, `hypotheses`, `missing_information` and `recommended_actions` using their statement kinds. Show evidence quality and source separately and use the top-level clarification for the next interaction. The Advisor also includes its referenced evidence and optional scenario evidence and assumptions. Future Profession-Aware AI can extend the interpretation catalog, and future Voice AI can render the same statements and evidence.

The previously verified local MariaDB 10.11.15 schema contains `users`, `businesses`, `transactions`, `evidence`, `financial_profiles`, and `sharing_consents`. The AI service uses no direct database connection.

## Tests

```bash
pytest -q
```

The default suite uses fictional data and mocked provider responses. To run one live Groq interpretation of the fictional Monitor fixture, set your key locally and run:

```bash
MIZAN_RUN_LIVE_GROQ=1 pytest -q tests/test_groq.py::test_live_groq_financial_interpretation
```

To run the equivalent Gemini probe:

```bash
MIZAN_RUN_LIVE_GEMINI=1 pytest -q tests/test_gemini.py::test_live_gemini_structured_output
```

Each optional probe performs at most one generation request and may consume quota.
