# Smart Inbox AI

### Personal Intelligence Hub · Event-Driven Information & Productivity Platform

A personal workspace that turns incoming email into something you can act on. Smart Inbox combines a unified inbox, local AI analysis, tasks, a calendar, job applications, daily time tracking, and read-only portfolio research in a Vue dashboard, with a Windows desktop launcher and optional private iPhone access.

Built with **Java 17, Spring Boot, Spring Cloud Gateway, RocketMQ, Redis, Spring Data JPA, H2, Vue 3, and Ollama**.

**Project scope:** a working, single-user application hosted on a trusted local computer. An optional paired iPhone web app reaches that computer through a private Tailscale network. The services run as separate processes; this repository does not claim a production cloud deployment, multi-tenant security, or measured production-scale throughput.

[Screenshots](#screenshots) · [Try the UI](#try-the-ui-no-accounts-needed) · [Features](#features) · [Architecture](#architecture) · [Run locally](#run-locally-windows) · [Tests](#tests)

## Try the UI (no accounts needed)

With Node.js 22.13+ within the 22.x release line, or Node.js 24+, preview the application without connecting a mailbox, starting Java/Docker, or loading a model:

```powershell
cd smart-web
npm ci
npm run demo
```

Open **http://127.0.0.1:5179/demo.html**. The demo uses the real Vue interface with fictional fixtures and supports the **dashboard, daily brief, news editions, mail list/details, and job-application board with local Excel export**. It is a read-only visual preview: other panels and write actions are intentionally unavailable, and no live AI analysis runs.

The separate demo configuration has no backend API proxy or runtime-control plugin. Demo requests resolve to fixtures or fail explicitly; location access is disabled. Use the [full local setup](#run-locally-windows) for live integrations and persistent workflows.

## Screenshots

The screenshots use the **English interface and synthetic demonstration data**. Names, messages, applications, and tasks shown here are examples, not a real inbox or personal records.

### Eight shortcuts on one dashboard

The desktop home screen uses **four equal-width cards per row** with a consistent height and spacing. At 820 CSS pixels or narrower the same cards reflow into two columns. The star field, dark panels and colored accents continue into the mail, calendar, task and job views.

| Row | First | Second | Third | Fourth |
| --- | --- | --- | --- | --- |
| Top | Mail center | Local weather | Tasks | Calendar & courses |
| Bottom | Job applications | Stock center | Trends & news | Watch center |

- Open **Starred** or **Snoozed** directly from the mail card. The weather card shows the hourly temperature trend and peak rain probability when available.
- Check due and overdue counts on the task card. Add new items in **Tasks**. The separate quick-entry bar has been removed.
- Open **Daily brief** or **News brief** beside the clock. The task card also opens the Today view.
- Open **More** below the grid for focus tracking and coding practice. Desktop users also have phone pairing, credentials and backups there. The language switch stays in the footer.

![English dashboard with synthetic demonstration data](docs/images/dashboard-en.jpg)

### Daily brief and news brief

**Daily brief** combines recent mail from the five-day inbox window, due reminders, open tasks and weather. The processor prepares a Chinese report with local Ollama before you open the page. Open the original email or expand a task directly from an item. **Keep** carries an item forward. Removing a mail item hides that message from future briefs. Removing a task or forecast applies to the current edition only. Source messages and tasks stay intact.

**News brief** separates Chinese and English reporting from the previous 24 hours. Each story includes its publisher, publication time, highlights and a link to the article. A local model selects supporting sentences. If the model is unavailable, the app labels the source excerpts. The two editions refresh independently and retain the last successful result on failure.

Both reports refresh at **09:00 on the host computer** and catch up after a missed run. The desktop offers manual updates. News retrieval contacts public publishers. The personal briefing uses a loopback model endpoint and stores its encrypted report and choices locally. The demo uses sample reports and disables changes.

### Email with context and follow-up actions

Read the message, manage its local inbox state, and request an explanation or review suggested tasks.

![English mail interface with synthetic demonstration messages](docs/images/mail-en.jpg)

### Job applications connected to recruiting mail

Track an application from preparation to outcome, with related messages and suggested next steps.

Choose **Export all XLSX** to download every saved application, including stages hidden by filters. The workbook has one row per record, a frozen header and Excel filters. It includes company, role, location, submission status, stage, outcome, application date and follow-up date. Missing dates stay blank.

Preparing without a submission date means **Not submitted**. A date on a preparing record or an unknown stage means **Check status**. All later stages count as **Submitted**, including rejected and withdrawn applications. A role absent from the tracker has no known status.

The browser creates the file locally, excluding mail, notes, links and internal IDs. Review the remaining fields before sharing the workbook. There is no automatic upload to an AI service.

![English job application tracker with fictional companies and roles](docs/images/career-en.jpg)

## Features

| Area | What it does |
| --- | --- |
| **Unified inbox** | Collects recent Gmail, QQ Mail, and Outlook/Microsoft 365 messages. Supports search, source filters, local read state, stars, snoozing, and HTML message details. |
| **Local AI assistance** | Classifies and summarizes incoming mail; produces on-demand Chinese explanations and task suggestions with source evidence. Suggestions become tasks only after confirmation. |
| **Tasks & calendar** | Stores priorities, deadlines, completion status, recurring events, and course/interview schedules. Shows time conflicts and overdue work. |
| **Job applications** | Tracks preparation, applied, assessment, interview, and outcome stages. Recruiting-mail suggestions can link a message, update a stage, and create selected preparation tasks. |
| **Focus & review** | Automatically starts **ineffective time** with the app runtime; switches between effective and ineffective time with Enter across app pages, excluding text entry and other interactive controls. Stores daily totals locally with 7-day, 1-month, and 3-month views. |
| **Coding practice** | Records independently solved vs. needs-practice problems, groups by topic, and randomly selects a weak problem. Topic notes and individual solutions support text, code, and screenshots. |
| **Discovery** | Offers weather, social trends, U.S. news, independent Douban/IMDb/Rotten Tomatoes charts, and a personal watchlist. Source health and cached-data status are visible. |
| **Portfolio research** | Reads IBKR positions, cash, account balances, and available history; stores a stock watchlist and on-demand Chinese GPT reports. Charts offer 2-hour, 1-day, 1-week, 15-day, 1-month, and 1-year ranges, subject to available data. No order placement. |
| **Desktop & operations** | Windows WebView2 shell, tray controls, standby/resume, source diagnostics, AI queue status, and personal-data backup/restore. |
| **Private iPhone companion** | Paired HTTPS access through Tailscale Serve, including on cellular or school Wi-Fi. Supports allowed business workflows while keeping credentials, backups, account authorization, and computer lifecycle controls on the PC. |

The English/Chinese toggle changes the **interface**, not the user's mail, notes, titles, or generated reports. Chinese mail analysis and news briefs remain Chinese. English mode uses its own English philosophy quotes on the home screen.

### A typical workflow

1. A new assessment invitation is collected and processed asynchronously.
2. The inbox shows its source, summary, classification, and priority.
3. The user opens the full message and requests an explanation or reviews extracted actions.
4. The user confirms the matching application and chosen preparation tasks.
5. The task appears alongside calendar deadlines; the user can switch to effective time while working and review daily time totals later.

Marking a message read in Smart Inbox hides it from the local inbox and removes its unconfirmed mail-planning suggestions. Tasks already accepted by the user remain. These actions do **not** change the source mailbox's read or starred state.

## Architecture

```mermaid
flowchart LR
    Sources["Gmail / QQ IMAP<br/>Outlook Graph or desktop bridge"] --> Collector["Collector :8082"]
    Collector -->|"EMAIL_RAW_TOPIC"| MQ["RocketMQ"]
    MQ --> Processor["Processor :8083"]
    Collector -.->|Sync index over HTTP| Processor
    Processor <--> Redis["Redis<br/>processing locks and AI cache"]
    Processor <--> DB[("H2 file database<br/>JPA entities and user state")]
    Processor --> AI["Bounded AI scheduler"]
    AI --> Ollama["Local Ollama model"]
    Feeds["News / trends / charts / weather"] --> Processor
    Processor --> IBKR["IBKR read-only data"]
    Processor -->|"Manual research request"| GPT["Authorized GPT connection"]
    UI["Vue 3 UI :5173<br/>Browser or WebView2"] --> Gateway["Gateway :8080"]
    Phone["Paired iPhone web app"] --> Private["Tailscale Serve<br/>pairing + API allowlist"] --> Gateway
    Gateway --> Processor
    Gateway --> Collector
```

### Why split a single-user application?

After a few days offline, the collector can find a batch of messages in one sync. Fetching mail takes network I/O. Summarizing each message can take much longer, especially when the local model is loading. The collector publishes each message to RocketMQ and can move on once the broker accepts it. It does not wait for the summary. A slow processor can still delay what appears in the inbox.

| Process | Responsibility | Cost or limitation |
| --- | --- | --- |
| Gateway | Routes the desktop and web API requests to the two services. | Another JVM and network hop. A single backend could handle routing directly. |
| Collector | Talks to mail providers and reconciles message IDs with the processor's [sync index](smart-collector/src/main/java/com/smartinbox/collector/service/impl/MailSyncIndex.java). | The index lookup still uses HTTP. The services are only partly decoupled. |
| Processor | Consumes mail, schedules local inference and owns the H2 records. | A backlog delays new summaries. Tasks and other business APIs also share this process. |

A local thread pool could also run work asynchronously. RocketMQ adds a persistent buffer across process restarts and supports redelivery. The [consumer](smart-processor/src/main/java/com/smartinbox/processor/listener/EmailConsumer.java) checks message identity before inference and relies on a database uniqueness constraint when saving. A retry can still repeat inference if the process stops before saving.

All three services run on one computer, so a host outage affects all of them. If minimizing installation and maintenance were the only goals, a modular monolith with a database-backed job queue would be a simpler option.

### RocketMQ memory on a desktop

One Windows desktop run with the RocketMQ 5.1.0 image showed **4.20 GiB of broker container memory before tuning and about 338 MiB after 23 minutes of normal mail sync**. These are two observations from `docker stats` on the same machine. They cover the broker alone. Traffic, uptime and garbage collection can change the result.

The image sized the broker's initial heap to its maximum (about 3.8 GiB on that host) and touched its pages at startup. The [Compose settings](docker-compose.yml) now let the JVM grow the heap on demand.

| Service | Initial heap | Young generation | Other changes |
| --- | ---: | ---: | --- |
| Broker | 256 MiB | 64 MiB | Disable heap pre-touch and use 2 MiB G1 regions. |
| NameServer | 128 MiB | 32 MiB | Keep the image's collector settings. |

The image still sets the maximum heap. After the restart, all three mail sources synced, the active consumer group caught up, and neither queue container reported an out-of-memory kill. A smaller young generation can increase collection frequency. Peak throughput, tail latency and long-running memory use remain unmeasured.

To check your own instance after a normal desktop restart, sample these commands again after a sync cycle.

```powershell
docker stats --no-stream smart-rmqbroker smart-rmqnamesrv
docker exec smart-rmqbroker jcmd BrokerStartup VM.flags
docker exec smart-rmqbroker sh mqadmin consumerProgress -n rmqnamesrv:9876
```

### Desktop startup and safe shutdown

On one Windows machine with Docker Desktop already running, I compared the last normal desktop session before the change with a verification run after it. The desktop figures are approximate. The earlier session used whole-second log timestamps and the verification used a stopwatch.

| Measured interval | Before | After |
| --- | ---: | ---: |
| Desktop launch to successful WebView navigation | ~35 s | ~31 s |
| Backend startup checks before launching JVMs | 3.52 s | 0.44 s |
| Exit request to desktop process termination | ~25 s | ~19 s |
| Combined stop time for the three Java services | 9.32 s | 2.58 s |

The backend checks and Java stop times are part of their respective desktop intervals. JVM initialization varied between runs, and container shutdown still took about 12 seconds in the final run. Cold starts and busy inboxes can take longer.

**Startup.** The [launcher](scripts/backend-startup.ps1) takes one snapshot of listening ports and looks up owners only for occupied ports. It still checks JAR paths, process ownership and liveness. The three JVMs already launched concurrently. The final readiness probe requests mail summaries through the gateway.

**Shutdown.** The [runtime controller](scripts/runtime-action.ps1) waits on process handles in gateway, collector, processor order. It checks for remaining services before stopping their dependencies. Two failures during testing shaped the safeguards.

- A stalled Docker status query blocked the outer shutdown loop. The [read-only query helper](scripts/docker-query.ps1) gives each supported query 10 seconds. A timeout ends only that query client and reports an unconfirmed shutdown for retry.
- An interrupted summary reached the database write path during shutdown. The [mail consumer](smart-processor/src/main/java/com/smartinbox/processor/listener/EmailConsumer.java) now allows up to 180 seconds for active work to finish. Idle workers can exit immediately. If an interrupt is detected after analysis, the consumer skips the write and signals failure for redelivery. An ownership check protects lock release, and a database uniqueness constraint guards against duplicates.

To compare runs, record the desktop boundaries separately and inspect `startup-timing.log` and `shutdown-timing.log` in `.smart-inbox/runtime/`. After restarting, check the mail API, consumer lag and the persisted record for a test message. A clean process exit alone cannot confirm delivery.

### Engineering highlights

- **Retry-safe ingestion:** stable message identities, collector checkpoints, Redis locks with ownership-checked release, and a database uniqueness constraint work together to handle duplicate delivery. Failed consumer work is surfaced to RocketMQ for retry.
- **Bounded local inference:** one shared priority queue limits concurrent model calls, combines identical in-flight requests, and includes queue time in each request's deadline. Interactive requests take priority over queued background analysis; running work is not preempted.
- **Smaller reads:** paginated inbox queries project list fields without loading full text/HTML bodies. Revision checks, visibility-aware polling, and cached source responses reduce unnecessary transfers and repeated work.
- **Explicit state ownership:** synchronization enriches message bodies without overwriting local read/star state. Version checks reject stale edits to tasks and other personal records with conflict responses.
- **Human-reviewed AI actions:** structured model output is validated; task proposals retain source evidence. Company identity is checked before recruiting mail is matched to an application, and ambiguous matches require user selection.
- **Runtime-owned time tracking:** a heartbeat lease bounds active sessions when the computer sleeps or the runtime disappears. Category changes are serialized, and stale requests cannot silently switch a newer session.
- **Narrow remote access:** the phone entry point checks Tailscale identity, pairing, origin, and an explicit method/path allowlist. It is separate from the desktop management surface.
- **Recoverable UI and runtime:** lazy panels have loading, timeout, and retry states. Standby shuts down project services and unloads the configured model, while retaining a lightweight interface for resuming.

See [architecture and failure-handling notes](docs/architecture.md) for code entry points, tradeoffs, and test coverage.

### Repository layout

| Path | Responsibility |
| --- | --- |
| `smart-collector/` | Mail connectors, synchronization, source health, credential vault |
| `smart-processor/` | Queue consumer, AI scheduling, persistence, productivity APIs, public-source adapters |
| `smart-gateway/` | Routes browser API requests to local services |
| `smart-web/` | Vue application, locale dictionaries, component and utility tests |
| `desktop/` | Windows C# WebView2 shell and native bridge |
| `scripts/` | Startup, installation, desktop serving, standby, and runtime tests |
| `smart-user/` | Reserved service scaffold; not part of the default runtime |

H2 is the current application database. The default startup uses only **Redis and RocketMQ** containers. MySQL, Nacos, Milvus/etcd/MinIO, Prometheus, Grafana, and the RocketMQ dashboard are optional Compose services, not prerequisites for daily use. Vector retrieval is disabled by default.

The project includes Spring AI dependencies and an optional `VectorStore` integration. Mail and other local AI features use Java `HttpClient` against Ollama's OpenAI-compatible endpoint, through the custom request scheduler. Stock research is a separate, manually requested remote GPT integration; its account/model availability depends on the provider connection.

## Run locally (Windows)

The supported convenience scripts target Windows. The desktop installation is tied to the checkout path and uses locally installed runtimes; it is not a self-contained installer for every operating system.

### Prerequisites

- Java 17 and Maven on `PATH`
- Node.js 22.13+ within 22.x, or Node.js 24+, and npm
- Docker Desktop running with Linux containers
- Ollama and sufficient memory for the configured model
- For the desktop shell: .NET Framework 4.8 and Microsoft Edge WebView2 Runtime
- For Outlook's desktop bridge: **classic Outlook**, signed into the intended account in the same Windows user session, with a valid default profile and profile prompting disabled. The bridge uses a background COM session without requesting the main window; Outlook itself may remain as a background process. Account authentication or profile repair still requires the user. The alternative Microsoft Graph connector requires an app registration and tenant-permitted authorization.

### 1. Configure your own environment

From PowerShell in the repository root:

```powershell
Copy-Item config.example.ps1 config.local.ps1
```

Edit `config.local.ps1` before starting:

- Set a nonempty `REDIS_PASSWORD`; Compose requires it.
- Keep the checkout directory named `smart-inbox-ai`, or set `$env:COMPOSE_PROJECT_NAME = 'smart-inbox-ai'` in this local file so standby can identify the project's containers.
- Fill in only the mail accounts you intend to connect. Gmail uses an app password; QQ Mail uses its IMAP authorization code.
- Configure Outlook's account and authorization for the selected connector.
- Optionally set `SMART_INBOX_MANAGEMENT_PASSWORD_SHA256` to the SHA-256 verifier of a management password you choose. Without it, the credential-management UI remains locked.

The startup scripts load this ignored local file. No real accounts, tokens, database files, or model weights are included in the repository. A fresh installation starts with no personal records.

### 2. Install dependencies and the model

```powershell
Push-Location smart-web
npm ci
Pop-Location

ollama pull qwen3.5:9b-q8_0
```

The default model is configured in `smart-processor/src/main/resources/application.yml`. Downloading and loading it can take time and significant disk/memory space. Model latency depends on the machine. If you change models, keep the processor configuration and standby model handling consistent.

### 3. Start the web application

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/start-smart-inbox.ps1
```

This starts the minimal containers, builds the Java modules, starts Collector/Processor/Gateway, and opens **http://127.0.0.1:5173/**. It uses a project-local Maven cache at `.codex-m2/`.

Once the queue route is ready, the launcher starts the backend services and checks the mail API through the gateway. See [desktop startup and safe shutdown](#desktop-startup-and-safe-shutdown) for the checks and measured timings.

After a successful build, use `-SkipBuild` for subsequent starts:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/start-smart-inbox.ps1 -SkipBuild
```

| Component | Default port |
| --- | --- |
| UI / desktop web server | `5173` |
| Gateway | `8080` |
| Collector | `8082` |
| Processor | `8083` |
| Redis on the host | `6380` |
| RocketMQ nameserver / broker | Preferred host ports `29876` / `30911`; startup selects an available alternative when needed |
| Ollama | `11434` |

Backend startup and the desktop launcher check port ownership. Queue startup checks Windows reserved ranges and persists the selected ports in ignored local runtime state; the nameserver's container port remains `9876`. The web startup script reuses an existing listener on port 5173, so make sure it belongs to this app. The scripts do not terminate unrelated programs. Logs are written to `.run-logs/`; local startup stage timings are recorded under `.smart-inbox/runtime/`.

### 4. Optional: install the desktop launcher

After building the backend, exit any running Smart Inbox desktop instance, then run:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/install-desktop.ps1
```

The script builds the frontend and C# shell, downloads the pinned WebView2 SDK if needed, and creates Desktop/Start Menu shortcuts. Keep the checkout in place, or reinstall the launcher after moving it.

- **Close window:** hides the app to the tray; background collection continues.
- **Standby:** pauses collection and AI work, stops this project's backend/containers, and unloads its configured model.
- **Exit app:** stops the project runtime and closes the desktop shell. Shared Docker Desktop and the Ollama service remain installed/running independently.

Shutdown requests a graceful stop of the owned Java services before stopping their dependencies. RocketMQ receives its own shutdown commands. Bounded waits report an incomplete shutdown instead of force-killing project JVMs or silently claiming success; container operations are restricted to the matching checkout and Compose project.

Before rebuilding a running installation, use its normal exit/standby controls. Backend source changes require rebuilding the JARs; desktop frontend changes require rebuilding `smart-web/dist`.

### 5. Optional: connect a private iPhone

Follow [Private iPhone access](scripts/MOBILE-ACCESS.md) to configure Tailscale Serve, generate a one-use pairing code on the PC, and add the site to the iPhone Home Screen. This is a web app, not a native App Store package. The computer must be awake with Smart Inbox running, and the phone must be connected to Tailscale. Standby pauses phone access.

The optional listener binds to `127.0.0.1:5174` behind private HTTPS. Do not replace Serve with public Funnel or expose the application/API ports to the internet. Pairings expire and can be revoked on the PC. Credential management, backup/restore, account authorization, and computer start/stop actions remain desktop-only; AI actions still require a manual request.

## Tests

From the repository root, run the Java regression suite:

```powershell
mvn "-Dmaven.repo.local=$PWD\.codex-m2" -pl smart-collector,smart-processor -am test
```

Run the frontend tests and production build:

```powershell
Push-Location smart-web
$testFiles = Get-ChildItem src -Recurse -Filter *.test.js | ForEach-Object FullName
node --test $testFiles
npm run build -- --configLoader runner
Pop-Location
```

Run the desktop/runtime JavaScript tests:

```powershell
$runtimeTests = Get-ChildItem scripts,desktop -Filter *.test.mjs | ForEach-Object FullName
node --test $runtimeTests
```

Run the PowerShell startup, shutdown, and silent Outlook regression checks:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/queue-ports.tests.ps1
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/startup-queue.integration.tests.ps1
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/backend-startup.tests.ps1
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/runtime-shutdown.tests.ps1
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/outlook-session.tests.ps1
```

Tests cover duplicate messages and retry paths, AI queue deadlines, query projections, task conversion, optimistic conflicts, calendar recurrence, application matching, backup validation, focus leases and keyboard guards, stock-data validation, mobile access controls, HTML sanitization, localization, and desktop/runtime boundaries. Most tests use mocks, synthetic fixtures, or an embedded database; passing them does not verify a live mailbox, broker/GPT login, physical iPhone, external feed, or local model. Those integrations also need a manual smoke check with your own configuration.

## Data, privacy, and limitations

- **Local-first, not fully offline:** application records live in the local H2 database and mail inference targets local Ollama. Mail providers, news/chart/weather sources, remote email images, IBKR, and manually requested GPT stock reports involve network access. Generating a stock report sends the selected research input to the authorized remote model.
- **Personal-use security boundary:** keep the runtime on a trusted local machine. Private paired mobile access is a limited companion interface, not a complete multi-user authentication/authorization layer. Publishing this source does not make the services safe for public internet exposure.
- **Credential separation:** the credential-management API returns masked values and stores the vault encrypted with AES-GCM. Its key is local to the same user account; protect the Windows account, local files, logs, and backups too.
- **Inbox window:** normal synchronization and inbox queries cover the last 120 hours, including mail already read in the source mailbox. Local stars and snoozed reminders have their own retention/display behavior.
- **AI is advisory:** generated analysis may be wrong or incomplete. Original mail remains available, long-message scope limits are disclosed, and accepting a task or application update is a user action.
- **Portfolio data has explicit limits:** missing balances are not zero; cash, buying power, and net liquidation value are different fields. Amounts in different currencies are not added together. The 2-hour portfolio chart uses locally observed account snapshots, so it cannot reconstruct time before recording began. Longer portfolio ranges and security prices depend on broker history; cached or unavailable data is labeled, and the app does not execute trades.
- **External sources can fail:** RSS, public pages, and provider responses can change or be blocked. Adapters use caches and source-status reporting; unavailable data is not a guarantee of an empty feed. These integrations are not official partnerships.
- **Backups have a defined scope:** the in-app export covers personal productivity records and local mail state, not credentials, OAuth tokens, raw mail bodies, or a full system image. It can still contain personal information and should remain private.
- **No personal data in the showcase:** public screenshots and fixtures are synthetic. Private interview notes, actual inbox data, runtime logs, secrets, and machine-specific configuration are excluded.
