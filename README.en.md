# LiteERP

**An open-source, lightweight ERP for small and mid-sized businesses: purchasing, inventory, sales, receivables/payables and management reporting, deployed with a single command.**

[简体中文](README.md) | English

[![Java](https://img.shields.io/badge/Java-17-blue)](https://openjdk.org/projects/jdk/17/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.3-6db33f)](https://spring.io/projects/spring-boot)
[![Vue](https://img.shields.io/badge/Vue-3.5-42b883)](https://vuejs.org/)
[![License](https://img.shields.io/badge/License-MIT-green)](LICENSE)
[![Stars](https://img.shields.io/github/stars/smallanorak/liteerp?style=social)](https://github.com/smallanorak/liteerp/stargazers)
[![Issues](https://img.shields.io/github/issues/smallanorak/liteerp)](https://github.com/smallanorak/liteerp/issues)

![Dashboard](docs/screenshots/02-dashboard.png)

> If this saved you the boilerplate, a [Star](https://github.com/smallanorak/liteerp) is the simplest way to help — and feel free to bring a real business scenario as an issue.

---

## Online demo

Demo site: **<http://www.nohub.site/erp/>**

| Username | Password | Role |
| --- | --- | --- |
| `demo` | `Demo@2026` | Read-only visitor |
| `sales01` | `Demo@2026` | Sales |
| `purchase01` | `Demo@2026` | Purchasing |
| `warehouse01` | `Demo@2026` | Warehouse |
| `finance01` | `Demo@2026` | Finance |

Only one read-only visitor account and four business-role accounts are exposed on the demo site: each can run its own documents but cannot see users, roles, tenants or system settings. No administrator account is published; ask the maintainer if you need an admin walkthrough. See [demo accounts](docs/DEMO-ACCOUNTS.md) for per-role menus. Data on the demo site may be modified by visitors; if a password no longer works, follow the steps in that document.

---

## Positioning and scope

Odoo requires a Python stack and PostgreSQL; ERPNext recommends 8 GB of RAM and needs substantial customization work; SaaS ERPs charge per seat and keep cost prices on vendor infrastructure.

LiteERP covers the purchase–inventory–sales–AR/AP workflow of 5–50 person trading companies with a single deployable unit and a compact codebase:

- One Spring Boot process — no microservices
- H2 file database for a zero-dependency start; MySQL + one compose file for production
- Multi-tenant built in (one instance can serve several companies)
- Documents, ledger entries and the acting user are mutually traceable

### Who it fits

- 20–200 person trading, wholesale or light-manufacturing companies with a warehouse, customer payment terms and batch or expiry tracking
- Teams that want to own their data: private deployment, modify the code, no per-seat pricing
- Scenarios that need "enough" rather than "everything" — a codebase one person can maintain

### Who it does not fit

- Factories that need manufacturing (BOM, work orders, routing) — not included, and forcing it will corrupt inventory
- Companies that need a general ledger, balance sheet and income statement — LiteERP stops at AR/AP and management reporting
- Groups requiring consolidated multi-entity reporting
- Teams that expect zero command line — you still install JDK 17 or run one compose file

---

## AI customer support assistant

A persistent "assistant" entry sits in the bottom-right corner and answers in-product questions such as "how do I create this order", "why was inventory not deducted", "how is gross margin calculated" — new hires no longer have to read the manual or interrupt a colleague.

It is not a raw LLM behind an input box:

- **Block first, then ask the platform**: an incoming message passes sensitive-word checks first (a hit returns a fixed reply and never reaches the platform), then local canned answers, and only then the FAQ platform; the answer is re-checked before display
- **Knowledge base first**: the FAQ knowledge base is searched first; a hit is returned directly with its source. Only on a miss does the model generate an answer, grounded in retrieved context
- **Streaming answers**: SSE token-by-token output, first characters within a second
- **Business-side guardrails** (`FaqGuard`): sensitive terms are blocked; off-topic questions (weather, stocks, chit-chat) are politely declined and steered back to the product; non-Chinese questions are answered in Chinese. Checks run before any upstream call, so blocked questions consume no model quota
- **Answer fallback**: model output passes the same guardrails; an off-target answer is replaced with a fixed reply instead of polluting the dialog
- **Feedback loop**: every answer has helpful / not-helpful buttons, flowing back to the FAQ platform to grow the knowledge base
- **Traceable**: one question shares a single traceId across ERP and the FAQ platform, so logs line up on both sides
- **Protocol-faithful**: `X-App-Id / X-Timestamp / X-Nonce / X-Signature` with HMAC-SHA256 over six segments; ask and feedback send `Idempotency-Key` (reused across retries so the platform computes once), streaming omits it as the platform requires

Integration is optional: with `liteerp.faq.enabled=false` the entry is hidden, the backend proxy is not started, and single-node deployments need no extra dependency. Credentials are provisioned server-side (`sys_faq_config` or `LITEERP_FAQ_*` env vars); there is no in-app integration settings page, and admins only maintain canned answers and sensitive words under Settings → Customer service. Guardrail word lists can be overridden through `LITEERP_FAQ_GUARD_*` environment variables without rebuilding. See [docs/FAQ-INTEGRATION.md](docs/FAQ-INTEGRATION.md).

---

## Quick start

```bash
# Backend (H2 file DB at ./data/liteerp.mv.db, survives restarts)
mvn clean install -DskipTests
java -jar lite-erp-server/target/lite-erp.jar --spring.profiles.active=dev

# Frontend
cd lite-erp-web && npm install && npm run dev
```

Open http://localhost:5173 and sign in with the admin account created on first `dev` boot (its default password is defined in `AdminInitializer`, local development only — change it before any deployment). API docs: http://localhost:8080/doc.html

For business data, pick one:

1. **First-run wizard**: on an empty account book, click **Import sample data** — 3 customers, 5 materials, 2 documents (one purchase receipt, one shipment, both confirmed)
2. **Command line** (same dataset, scriptable):

```bash
BASE_URL=http://localhost:8080 python3 scripts/seed_demo.py
```

The sample includes one batch expiring in 30 days and two materials with a floor price, so expiry alerts and price guards have something to show.

For the fuller dataset behind the screenshots on this page, run `python3 scripts/seed_showcase.py`. It provisions a separate account book ("Qingdao Jinggong Machinery") with 12 materials, 6 customers, 5 suppliers, and monthly purchase receipts, shipments and invoices from 2026-07 through 2026-12 — enough for inventory aging, batch expiry, expiry warnings and credit usage to all have real numbers. Re-running is safe: existing documents per month are skipped. It creates a separate local account book (tenant code `qdshow2`) with the seed account baked into the script — that account exists only for reproducing the screenshots locally and is not available on the public demo.

On a phone, open the same URL: screens narrower than 768 px land on `/#/m` automatically (stock, scanning, tasks, receipt/shipment confirmation). **Me → desktop version** overrides it for the session, and a banner at the top of the back office switches back.

Production shape:

```bash
docker compose -f deploy/docker-compose.yml up -d --build
```

Before going live: set `JWT_SECRET` (≥32 bytes — the app refuses to start without it), set `LITEERP_ADMIN_PASSWORD` (or let it generate a one-time password and force a change), and change the MySQL root password.

---

## Backup and recovery

Backup and restore are two scripts:

```bash
python3 scripts/backup.py --out backups          # login → admin API → verify manifest → save
python3 scripts/restore.py --file backups/liteerp-backup-*.zip --data-dir data
python3 scripts/smoke_test.py                    # must be all green after restore
```

The archive contains `manifest.json` (schema version and row counts for 11 key tables) plus the database payload. H2 uses the native `BACKUP TO` (online, no downtime); MySQL invokes `mysqldump` and exits with an error if the binary is missing, rather than producing an empty archive.

Restore drill result: 20 materials at backup time, one `SENTINEL-001` record added, service stopped and restored; the sentinel is gone, row counts return to 20 and the smoke test passes. The old database is renamed to `data.before-restore-<timestamp>` rather than deleted.

The settings page also shows the timestamp and size of the newest archive found in `backups/`. Backup failures are usually silent — the real risk is nobody noticing that it stopped running three weeks ago.

---

## Upgrading

Flyway migrations run at startup; no manual SQL, but keep this order:

```bash
python3 scripts/backup.py --out backups        # 1. back up with the OLD version
java -jar lite-erp-server/target/lite-erp.jar --spring.profiles.active=prod   # 2. swap jar, start
python3 scripts/smoke_test.py                  # 3. verify a full loop after startup
```

- An applied migration file cannot be edited, not even a comment — a checksum mismatch aborts startup. Add a new `V*.sql` instead.
- Upgrades do not backfill data: existing documents get no batch numbers, historical costs are not recalculated.
- Rollback means restoring the backup; there is no undo script.
- A full drill on a real database is recorded in [docs/UPGRADE-DRILL.md](docs/UPGRADE-DRILL.md).

---

## Observability

Every request carries a 16-character `traceId` in the `X-Trace-Id` header, in the response body, and at the start of every log line. Requests slower than one second get their own `慢请求` warning line. Threads that are not request threads keep the id too: `faq-stream-N` inherits it from the caller, the daily digest runs under `job-digest-xxxxxxxx`, and async tasks inherit it through an MDC task decorator. `/actuator/metrics` (including per-endpoint latency percentiles) is admin-only.

To diagnose slow save operations, start from the `traceId`: it is shown at the bottom-right of the page and matches the `X-Trace-Id` header, response body and log line.

For container or load-balancer probes, `GET /actuator/health` is whitelisted and needs no token; it returns `{"status":"UP"}` without exposing database details. Metric definitions (in Chinese) are documented in [docs/METRICS.md](docs/METRICS.md).

---

## Sales policy controls

Sales orders are validated at two points:

- **Credit limit** — checked when an order is *confirmed*, not saved: drafts stay free to edit, confirmation reserves the customer's open receivables plus this order against the limit. Zero/empty means unlimited.
- **Floor price** — `min_price` per material, compared in main-unit terms so "quoted per ton, limited per kg" can't slip through. Below it needs `sal:price-override`; over-credit needs `sal:credit-override`. Both codes ship granted to admins only.

The order dialog shows live credit usage (limit / used / this order / remaining), and a row turns red as soon as its quoted price drops below the floor.

## Management reporting

Three reports for periodic review:

- **Inventory aging** - remaining stock is bucketed (0-30 / 31-60 / 61-90 / 90+ days) by FIFO-allocating inbound transactions. The inbound date comes from the purchase receipt's business date, so a back-dated receipt ages from that date, not from the day it was keyed in. Valued at current moving-average cost, which keeps the four buckets summing exactly to the stock value and the report reconcilable against the ledger.
- **Monthly trend** - sales / cost / gross profit for the last N months, with empty months kept as zeros so a gap in activity is visible rather than smoothed over.
- **Last deal price** - the price this customer (or, for a new one, any customer) last paid, shown under the unit price with an apply button; the customer name is displayed so a price from another account is not mistaken for this customer's history.

---

## Comparison with comparable products

| | **LiteERP** | Odoo | ERPNext | Kingdee Jingdouyun |
| --- | --- | --- | --- | --- |
| Deployment | one jar / one compose file | Python stack + PostgreSQL | Docker + MariaDB + Redis | SaaS only |
| Time to first use | ~2 minutes (zero-dependency H2) | half a day+ | half a day to a day | minutes, but onboarding required |
| Memory | one JVM (~512 MB) | 2 GB+ | 8 GB recommended | n/a |
| Native Chinese | yes (UI, documents, Chinese tax rates) | language pack + community localization | usable, weak localization | yes |
| Multi-tenant | built in | enterprise edition | site-level | yes |
| Credit limit / floor price | built in, permission-gated override | config or custom code | has limits, heavy setup | yes, via approval flow |
| Customization | Java / Vue, clear module boundaries | Python, large codebase | Python + Frappe | closed |
| License | MIT (closed-source forks allowed) | LGPL / Enterprise | GPLv3 | commercial |
| Deliberately out of scope | manufacturing, GL, HR | everything, hence heavier | same | focused on micro-business |

**Positioning: LiteERP targets self-hosted purchasing, inventory, sales and AR/AP with reconcilable figures. Odoo or ERPNext are the appropriate choice when full module coverage and an implementation budget are available.**

---

## Screenshots

| Reports (margin / turnover / price trend) | Invoice ledger with matching |
| --- | --- |
| ![Reports](docs/screenshots/03-reports.png) | ![Invoices](docs/screenshots/04-invoices.png) |

| Batch balances and expiry | Stock balances |
| --- | --- |
| ![Batches](docs/screenshots/05-batches.png) | ![Stocks](docs/screenshots/06-stocks.png) |

| Aging analysis (FIFO buckets, total equals stock value) | Monthly trend (sales / margin) |
| --- | --- |
| ![Aging](docs/screenshots/14-aging.png) | ![Trend](docs/screenshots/15-trend.png) |

| Purchase receipts | Multi-UoM materials (primary + secondary) |
| --- | --- |
| ![Purchase receipts](docs/screenshots/07-purchase-receipts.png) | ![Multi-UoM](docs/screenshots/10-materials-unit.png) |

| First-run wizard (three steps on an empty database) | Sales-order credit gate (blocked before submit) |
| --- | --- |
| ![Setup wizard](docs/screenshots/09-setup-wizard.png) | ![Credit gate](docs/screenshots/13-credit-floor.png) |

| Reports · today (overdue receivables / expiring in 30 days) | Report export (CSV / print) |
| --- | --- |
| ![Reports today](docs/screenshots/16-reports-today.png) | ![Report export](docs/screenshots/11-reports-export.png) |

| System settings (company profile, assistant entry) | Login (tenant code is optional) |
| --- | --- |
| ![System settings](docs/screenshots/12-backup.png) | ![Login](docs/screenshots/01-login.png) |

Mobile stock lookup and barcode receiving (phone viewport; opening the admin URL below 768px switches automatically):

<img src="docs/screenshots/08-mobile.png" width="330" alt="Mobile">

Screenshots come from a real local dev database seeded by `scripts/seed_showcase.py`: desktop at 1600×1000, mobile at 390×844, refreshed together with UI changes.

---

## Capability matrix

| Area | Capability |
| --- | --- |
| Master data | Materials (code, spec, tax rate, shelf life, batch flag, **primary + secondary UoM with conversion rate**), customers, suppliers, warehouses, units; Excel import/template with all-or-nothing validation and row numbers |
| Purchasing | Purchase orders (draft/confirm/close/void, **can order in secondary UoM**), receipts (partial, over-receipt guard, production date), **purchase returns** (per line, over-return guard, red-letter payable) |
| Sales | Sales orders, shipments (over-shipment guard, automatic cost transfer, **secondary UoM ordering**), **sales returns** (restock at original cost, red-letter receivable), reversal of confirmed shipments |
| Approval | Document-level approval engine: per-document-type node templates picked by amount, tasks routed to a department head or a named user, approve / send back one node / return to requester, a single approval center, and the last node posts the document; a lone administrator is let through instead of deadlocking the first document |
| Inventory | Warehouse × material balances, movement ledger, moving weighted average cost, low-stock warnings, opening balance import, stock adjustments, **warehouse transfers** (cost conserved), **Excel export for stock/ledger/batches/AR-AP** |
| Batch and expiry | Batch-managed materials, batch number on every movement, batch balance aggregated from the ledger (so batch and stock books cannot disagree); **expiry computed from production date + shelf life**, near-expiry and expired warnings on page, API and mobile |
| Tax | Documents store amount, net amount and tax amount; per-material tax rate (13% default); AR/AP and invoice ledgers share the same basis |
| AR/AP | Receivables/payables ledger (with opening import), four-bucket aging, per-partner summary, settlements, line-by-line write-off and un-write-off |
| Invoices | Input/output invoice ledger, **invoice-document matching (partial, unmatch, balance checks), smart suggestions, discrepancy list** |
| Reports | Management dashboard, margin ranking by customer/material, inventory turnover days, purchase price trend, **Excel export for all four reports (with the calculation basis written inside the file)**, customer/supplier statements |
| Printing | A4 templates for receipts, shipments and statements, with amount-in-words and signature blocks |
| System | Multi-tenant provisioning/suspension/renewal (deletion is an ops-only API, no UI entry), JWT login (**optional tenant code for multi-tenant logins**), 30 permission codes with menu/route/button levels, user management, audit log, system settings, **daily digest push** (WeCom / DingTalk / Feishu, previous-day numbers at 09:00, with preview and manual send), **plugin SPI**, **one-click backup**, **traceId + admin metrics** |
| AI assistant | Floating entry with **SSE streaming answers**, **knowledge-base-first retrieval**, **sensitive-term and off-topic blocking**, answer fallback, helpful/not-helpful feedback, shared traceId with the FAQ platform; entry hides itself with no extra dependency when unconfigured |
| Mobile | `/m`: five bottom entries (home / stock / scan / tasks / me), stock and near-expiry lookup by scan or code, and confirming draft receipts and shipments on site; opening any back-office URL on a narrow screen lands here, with a "desktop version" switch under Me |
| UI | Three row densities, light / dark / follow-system themes (charts repaint), per-page column visibility, **row actions collapsed into an overflow menu**, **narrow-screen fallback to mobile**; all colors come from `src/styles/theme.css` tokens |

---

## Calculation basis and boundaries

Every metric has a stated calculation method, so report figures can be reconciled against source documents:

- **Inventory cost**: moving weighted average. Receipts recompute `(old value + incoming value) / (old qty + incoming qty)`; issues are costed at the current average.
- **Gross margin**: confirmed shipments minus confirmed sales returns, minus cost of goods shipped. Undelivered orders excluded.
- **Turnover days**: ending inventory value ÷ average daily cost of goods shipped over the range.
- **Statement**: ending = opening + period activity − period payments. The three figures must reconcile; otherwise the account is treated as inconsistent.
- **Batch balance**: aggregated from the movement ledger rather than a separate balance table, so batch and stock quantities share one source.
- **Multi-UoM**: stock, cost and reports are always in the primary unit; secondary units exist only at data entry.

---

## Technology stack

- **Backend**: JDK 17, Spring Boot 3.3, MyBatis-Plus 3.5, Flyway, Spring Security + JWT, Apache POI
- **Database**: MySQL 8 (production) / H2 file database (dev and local use, MySQL compatibility mode)
- **Frontend**: Vue 3.5, Vite 5, Element Plus (on-demand imports, **101 KB gzip first load**), Pinia
- **Deploy**: Docker Compose + Nginx
- **CI**: GitHub Actions — `mvn verify`, frontend build, **starts the application to run HTTP smoke tests and a backup check**, builds and pushes the image on tags

## Verification

```bash
mvn test                                        # 92 JUnit cases
python3 scripts/smoke_test.py                   # 23-step end-to-end over HTTP
python3 scripts/verify_multi_unit.py            # 2 t in → 2000 kg, 0.5 t out → 1500 kg
node scripts/verify_id_precision.mjs            # snowflake IDs survive JSON.parse
python3 scripts/preview_server.py             # serve dist, proxy /api -> 8088
pwsh scripts/verify-ui.ps1 -BaseUrl http://127.0.0.1:4180   # headless UI check: cards, menus, table rows, zero console errors
python3 scripts/bundle_size.py                  # first-load gzip must stay under 150 KB
```

UI changes are tested locally before shipping: start the jar on 8080 and `npm run dev` on 5173, then run `desktop.py`, `desktop2.py`, `flows.py`, `sweep.py desktop|laptop|mobile`, `mobile.py` and `guard.py` under `scripts/ui-smoke/`. Playwright drives the local Edge build headlessly and leaves screenshots behind. It checks the DOM after real clicks and horizontal overflow, not just "the build passed" — the last round caught two issues that were invisible online (the report page calling a method that lives on another API module, and back-office pages overflowing by 364 px on a phone). Prerequisites and per-script coverage: [scripts/ui-smoke/README.md](scripts/ui-smoke/README.md).

The "numbers reconcile" test group earned its keep on day one: it caught a real bug where reversing a shipment without an explicit cost silently zeroed the inventory average cost (goods still there, value gone). Fixed and covered.

---

## Support and contact

This project was built by one person against real business operations: no sales team, no growth budget. Whether people who need it can find it depends almost entirely on stars and on issues that record real usage. So:

- **Found it useful**: hit [Star](https://github.com/smallanorak/liteerp), and pass the repo to a colleague still fighting spreadsheets — that helps more than praise
- **Something is broken**: open an [issue](https://github.com/smallanorak/liteerp/issues) with the version (`git rev-parse --short HEAD` or `/actuator/info`), reproduction steps, expected and actual result. Attach logs if you can: the traceId shown at the bottom-right of the page is the same one in the log line
- **You want a feature**: also an issue, titled "Feature: …", stating the business scenario and where you get stuck today. The bar is simple: useful to more than one account book, and it does not break document traceability
- **You need custom work**: existing WMS or accounting integration, document and print template changes, approval steps, private deployment with historical data migration, internal AI knowledge base wiring — leave a note in an issue with your industry, account-book size and target date, or email **[cxb_work@aliyun.com](mailto:cxb_work@aliyun.com)** with "LiteERP" in the subject if it is not something you want public. I will reply on feasibility, rough timeline and whether it is a paid engagement; "build it first and we will see" is not something I take on
- **Sending a PR**: read [CONTRIBUTING](docs/CONTRIBUTING.md) first; for anything spanning more than one module, open an issue to align first

Commercial use and closed-source distribution are already permitted by MIT (below) — no permission needed, no attribution beyond the license notice. If you ship it somewhere real, drop a note in the issues and I will mention it in the README (anonymously if you prefer).

---

## License

[MIT](LICENSE). Commercial use, modification and closed-source distribution are allowed; keep the copyright notice.
