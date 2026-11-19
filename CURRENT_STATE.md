# FieldOS — Current State

Last updated: 2026-10-04

## Done
- Product discovery, MVP scope frozen → `FEATURES.md`
- KMP project generated with the official JetBrains wizard (kmp.jetbrains.com) into `client/`
  - Targets: Android, iOS (Compose UI), Web (Compose, wasmJs + js)
  - Verified: `:androidApp:assembleDebug` and `:webApp:wasmJsBrowserDistribution` build successfully; web build renders in Chrome
- Firebase project created: `fieldos-saha` (display name FieldOS)
  - Apps registered: Android `com.fieldos`, iOS `com.fieldos.FieldOS`, Web `FieldOS Web`
  - Not yet enabled: Auth providers, Firestore, Storage, FCM config

## Version matrix (verified compatible)

| Component | Version | Note |
|---|---|---|
| Android Studio | 2026.1.3 (Quail 3) | supports AGP 7.1–9.3 |
| AGP | 9.1.1 | wizard default; ≤ 9.3 required by IDE |
| Gradle | 9.5.1 | wrapper |
| Kotlin | 2.4.20 | KMP supports AGP 8.5.2–9.3.1, Gradle 7.6.3–9.7.0 |
| Compose Multiplatform | 1.12.1 | material3 1.12.0-alpha03 |
| Lifecycle (JB) | 2.11.0 | |
| JDK | 21 (Gradle daemon toolchain, Azul) | build with Android Studio JBR |
| compileSdk / targetSdk / minSdk | 37 / 37 / 24 | |

Do not bump AGP above 9.3 while on Android Studio 2026.1.3.

## Local build notes (Windows)
- Project path contains non-ASCII characters (`AkıllıSahaOperasyon`), so `client/gradle.properties` sets `android.overridePathCheck=true`.
- `client/local.properties` must use forward slashes: `sdk.dir=C:/Users/<user>/AppData/Local/Android/Sdk`.
- Build: `JAVA_HOME="<Android Studio>/jbr" ./gradlew :androidApp:assembleDebug :webApp:wasmJsBrowserDistribution`

- User journeys → `docs/USER_JOURNEYS.md`, information architecture → `docs/INFORMATION_ARCHITECTURE.md`
- Figma file `0ifiUA7brytwFxCAlsKjIo` (was empty): cover + 5 concept pages, each with mobile home, mobile task detail, web dashboard, web operations map (1440×900, 390×844)
  - 01 Premium Enterprise · 02 Operations Command Center · 03 Data Intelligence · 04 Modern SaaS · 05 Human-Centered Field

- Direction chosen: **01 Premium Enterprise** + elements from 05 (team cards with Call/Message, "Senden bekleyenler", plain-language summary, team card on map) + new feature F18 two-way messaging
- v2 screens on page "01 · Premium Enterprise" (y=1320 row): mobile home v2, mobile team chat, web dashboard v2, web Messages, web map with team card

- v2 screens approved by user (2026-10-04)
- Design system built in Figma → see `DESIGN_SYSTEM.md` (3 variable collections / 101 variables with Light+Dark, 16 text styles, 2 effect styles, 42 icons, 32 component sets)

- Design system approved by user (2026-10-04)
- Compose foundation in `client/shared`:
  - `designsystem/theme`: `FosTheme` (Light/Dark `FosColors`, `FosTypography` with bundled IBM Plex, `FosSpace`, `FosRadius`, `FosStroke`) — names mirror Figma variables
  - `designsystem/icon`: 42 icons as vector drawables (generated from the Figma SVG set)
  - `designsystem/component`: Button, IconButton, Badge/StatusBadge, Priority, Avatar(+Stack), CountBadge, TextField, SearchField, Checkbox, SegmentedControl, Toggle, Card, Divider, KpiCell, StateBlock, SkeletonList, Banner, NavItem, MobileTabBar
  - `app`: adaptive shell (≥1280 sidebar, 840–1279 icon rail, <840 bottom tabs), navigation-compose 2.10.0-beta01
  - `core/model`: `Priority`, `WorkOrderStatus` state machine (+ tests, passing on Android host, JS, Wasm)
  - i18n: `values/strings.xml` (TR, default) + `values-en`
- Visual check: real-time headless Chrome via DevTools protocol at 1440/1024/390 — all three layouts render correctly

## Library decisions
- Added: navigation-compose 2.10.0-beta01 (recommended for CMP 1.12)
- Declared in catalog, added when first used: Koin 4.2.2, kotlinx-coroutines 1.11.0, serialization 1.11.0, datetime 0.8.0
- Firebase on Wasm: GitLive SDK supports wasmJs only in 3.0.0-alpha02 → decide in auth phase (options: abstraction with Firebase Auth REST on web, or GitLive alpha)

## Phase 5 — Authentication (in progress)
- Decision (user): `AuthService` abstraction with stable SDKs — Android: official Firebase SDK; web + interim iOS: Firebase Auth REST API
- Firebase: email/password provider enabled and deployed (`firebase.json`, `.firebaserc` → fieldos-saha). Firestore not created yet (location decision pending, irreversible)
- Client (`client/shared`): `core/auth` (AuthService, FirebaseRestAuthService + tests, session store), `FirebaseAndroidAuthService`, Koin DI (`di/initKoin`, per-platform `platformModule`), generated `ClientConfig` from untracked `client/firebase.properties`
- Backend (`backend/`): FastAPI modular monolith — config, JSON logging + request id, Firebase ID token verification, `Principal`/`Role`, `require_roles`, `ensure_same_tenant`, `/healthz`, `/v1/me`, work order state machine; 16 tests, ruff clean; Dockerfile for Cloud Run/Render
- Figma page **Auth** approved (2026-10-04). DS: Text Field gained `State=Filled`
- Firestore created in `europe-west3` (Frankfurt) — no Turkey region; lowest latency from Turkey. Rules locked (deny all; API-only access)
- Backend `modules/organizations`: create organization (caller → company_admin + custom claims), invites (create / public preview / accept, single use, 7-day expiry, email must match), audit log entries, Firestore repository behind a protocol. 27 tests; real-Firebase E2E script `backend/scripts/e2e_onboarding.py` passed 9/9 and cleans up after itself
- Client: `ApiClient` (bearer + 401 retry with forced refresh), `SessionManager` (Loading / SignedOut / NeedsOrganization / Ready / Unavailable), `AuthFlowViewModel` + `AuthFlowScreen` (login, reset, register 2 steps, join by invite) from the approved Figma; TR/EN strings; App gates on session. Verified visually at 1440/1024/390
- Docs: `SECURITY.md`, `API.md`

## Not done yet
- Invite emails are not sent (code returned by the API only)
- Interactive UI sign-in not exercised end-to-end in a browser (API path covered by the E2E script)
- Restrict Firebase API keys in Google Cloud Console (web referrer, Android package + SHA-1)

## Phase 7 — Work orders (branch `feature/work-orders`)
- Backend `modules/workorders`: domain (statuses, priorities, transitions, role rules, default SLA), Firestore repository (per-org `WO-NNNN` counter in a transaction, events subcollection, optimistic `version`), service, API (list/create/get/history/assign/transitions). 43 backend tests; real-Firestore E2E now covered by `scripts/e2e_firestore.py`
- Firestore composite indexes for work order filters deployed (`firestore.indexes.json`)
- API returns JSON 500 with request id for unhandled errors
- Backend `modules/workforce`: members and teams (list sorted by load, create); work order `summary` counts. 49 backend tests
- Figma page **Work Orders** approved (2026-10-04): web list, web detail, 7-step create wizard (dialog), mobile task list (offline banner), task detail with status-driven primary action, block/reject reason sheet, completion (checklist, photos, notes, send for review)
- Client (`feature/workorders`): web list (tabs with counts, search, priority filter, paging), detail (stepper, assignment, history, cancel/approve/send back with reasons), 6-step create wizard + success state; mobile task list (in progress / next / awaiting review) and task detail (accept/reject, start route → Google Maps, arrived, complete with note, report block, resume). Koin bindings, web routes `WorkOrders` + `workorders/{id}`, mobile Tasks tab. ViewModel tests in `commonTest`

## Workforce (branch `feature/work-orders`)
- Figma page **Workforce** approved (2026-10-04): teams, team detail, employees, employee detail, team/invite/skills dialogs, join with full name. Unused concept pages removed from Figma
- Backend: skill list, member skills/schedule/leave with computed presence, member detail (week stats, history), team update with one-team-per-person moves, invites with team + pending list. 63 tests
- Client (web): Teams (cards with load, next SLA, filters), team detail, Employees (presence tabs, filters, pending invites), employee detail (availability, weekly hours editor, skills); team editor, skills, invite and leave dialogs. Join by invite asks for the full name
- Demo data: `backend/scripts/seed_demo.py create|delete` (electric distribution: 13 users, 4 teams, 17 work orders; sign-in details in git-ignored `backend/.demo-credentials.json`)

## Dashboard (branch `feature/work-orders`)
- Backend `modules/dashboard`: KPIs per period, team cards, “waiting for you” decisions with a suggested team; work orders record `acceptedAt` / `completedAt`. CORS now allows `PUT`. 66 backend tests
- Web: Dashboard is the start page (greeting sentence, period switch, KPI row, team cards, pending decisions with one-click assignment); refreshes every 60 s and after in-app changes

## Live location + operations map (branch `feature/work-orders`)
- Figma page **Canlı konum** approved (2026-10-04): permission explanation, sharing / paused strip
- Backend `modules/location`: policy, position reports, pause, `/v1/live`; 7-day history with Firestore TTL; work orders geocoded on creation (Nominatim). 75 backend tests
- Android: location foreground service (30 s, stops when the server says so), explanation + permission prompt, sharing / paused strip in the technician app
- Web: operations map (MapLibre GL JS 5 + OpenFreeMap) embedded with `HtmlElementView`: work orders by priority, team members live (faded when stale / paused), popups with “open job”, list ↔ map selection, filters; refreshes every 10 s
- Demo: `seed_demo.py simulate` moves demo technicians (on the way → approaching their job)

## Notifications + real-time (branch `feature/work-orders`)
- Figma page **Bildirimler** approved (2026-10-05): web panel, preferences, mobile list, Android examples
- Backend `modules/notifications`: event fan-out from work order changes, SLA check loop, preferences, devices, FCM push (`work` / `work_critical` channels), 30-day TTL; `core/realtime` broker (in-memory or Redis) and `/v1/stream` SSE. 82 backend tests
- Client: `LiveUpdates` keeps an SSE connection and feeds the existing refresh signals (lists, dashboard, map); bell with unread count + panel on web, notification screen on mobile, preferences dialog; Android FCM service and token registration (removed on sign-out)

## Approvals (branch `feature/work-orders`)
- Figma page **Onay bekleyenler** approved (2026-10-05): review, blocked, unassigned / rejected, send-back dialog, empty state
- Backend: `GET /v1/approvals` (dashboard module); rejected work now counts as open and shows up as a decision; blocked work resumes at the step it stopped (BLOCKED → ACCEPTED allowed); sending back from review needs a note
- Web: decision list with tabs + detail (facts, note, history, team picker with the server's suggestion first); dashboard “Tümünü gör” links here

## Messages (branch `feature/work-orders`)
- Figma page **Mesajlar** approved (2026-10-06): web team chat + job chat, mobile chat entry on Görevlerim, chat list, chat. Old draft frames removed
- Backend `modules/messaging`: conversations per team and per work order (access derived from teams / assignment), messages with seq counters, read markers, system lines from work order changes, push via the `messages` preference group, SSE hints
- Web: Mesajlar page (thread list with tabs, conversation, context panel); mobile: chat button with unread badge on the task list, chat list, chat, “Sohbet” on task detail

## Assets (branch `feature/work-orders`)
- Figma page **Ekipman** approved (2026-10-06): web list, detail, new asset; mobile scan, scanned asset, fault report
- Backend `modules/assets`: register with QR codes, categories, maintenance interval + next date (due / overdue), one-click maintenance work order that advances the date when completed, field fault reports (technicians may create these unassigned work orders)
- Web: Ekipman list (tabs, search, filters), detail (history, maintenance, QR + print), add/edit, categories; work order wizard can link an asset. QR rendering and label printing use qrcode-generator (fieldos-qr.js)
- Mobile: Tara tab opens Google's code scanner (Play services, no camera permission), manual code entry, asset screen with “Arıza bildir”

## Reports (branch `feature/work-orders`)
- Figma page **Raporlar** approved (2026-10-06)
- Backend `modules/reports`: `/v1/reports` computed from work orders created / completed in the range plus open work; previous-period comparison
- Web: period (this week / this month / last 30 days / custom), team and region filters, KPI cards, daily chart, team and employee performance, category and asset distribution, overdue list; every table downloads as CSV (UTF-8 BOM, `;` for Excel); “Yazdır / PDF” opens a printable HTML report

## Settings (branch `feature/work-orders`)
- Figma page **Ayarlar** approved (2026-10-06): web profile, organization, users and roles, language and appearance; mobile profile tab
- Backend `modules/settings`: profile + photo, organization settings + logo, user roles / disable / invite cancel (company admin only). Images are 256 px JPEGs in Firestore because Cloud Storage needs the paid Blaze plan. Role and disable changes reach the API at once (custom claims are read with the cached account lookup)
- Web: Ayarlar with four sections; photos replace initials in employees, teams and chat. Language (Türkçe / English / device) and theme (light / dark / system) are stored on the device; changing language rebuilds the UI and returns to Settings
- Mobile: Profil tab (photo, name, phone, language, theme, notification preferences, sign out)

## Vehicles (branch `feature/work-orders`)
- Figma page **Araçlar** approved (2026-10-06): web list and new / edit vehicle dialog
- Backend `modules/vehicles`: fleet register, one team per vehicle, inspection / insurance / service dates; the nearest date flags the vehicle 30 days ahead or when overdue. No live vehicle tracking and no mileage log (MVP decision)
- Web: Araçlar list (tabs, search, team / status / type filters); clicking a row opens the same dialog for editing

## AI assistant (branch `feature/work-orders`)
- Figma page **AI Asistan** approved (2026-10-06): web first-run screen with suggested questions and conversation
- Backend `modules/assistant`: OpenAI Chat Completions with function calling over six read-only tools (work orders, teams, people, assets, vehicles, performance), organization-scoped through the existing services; per-organization daily question cap; provider behind a small `ChatModel` protocol (`FIELDOS_OPENAI_BASE_URL` accepts any OpenAI-compatible endpoint)
- Web: AI Asistan page; answers link the work orders they mention and name their sources; the conversation lives in the browser only
- Needs `FIELDOS_OPENAI_API_KEY` in `backend/.env`; without it the page says the assistant is not set up

## Completion report (branch `feature/work-orders`)
- Figma: Mobile · İşi tamamla (approved earlier), Web · İş emri detayı · Tamamlama raporu and Web · Ayarlar · Kontrol listeleri approved (2026-10-07)
- Backend `modules/inspections`: checklist templates per category ("Genel" fallback), photos (JPEG ≤1280 px in Firestore, no Blaze plan needed), report stored per work order; completing checks the template and sends the job to review
- Mobile: "İşi tamamla" opens the form (checklist, photos from the photo picker, note); a job sent back keeps what was filled in. Web: the report card on the work order detail; Ayarlar → Kontrol listeleri (company admins)

## Offline (branch `feature/work-orders`)
- Technician tasks seen online are kept on the phone (KeyValueStore) and open without a connection; status changes and "Onaya gönder" made offline are queued, shown at once, and sent in order when the server answers again (on the next request or every 20 s). The server stays authoritative: a queued change it refuses is dropped, its current state shown, and the user told (Figma: Feedback States / Offline banner)
- Photos need a connection; the cache and queue are cleared on sign-out

## Mobile Today tab (branch `feature/work-orders`)
- Figma: Mobile · Bugün (approved with the dashboard): date, shift and location sharing state, the next job (work in hand first, then nearest SLA) with its next step, today's other jobs, last sync time. The app now opens on this tab; it works offline from the saved tasks

## Mobile Map tab (branch `feature/work-orders`)
- Figma: Mobile · Harita approved (2026-10-07): the technician's open jobs as priority-coloured markers (MapLibre Native 13.6, OpenFreeMap tiles like the web, no key or fee), own position when location permission is granted, a bottom card with the next step and details. Jobs the geocoder could not place are counted with a hint; tiles need a connection

## Customer portal (branch `feature/work-orders`)
- Figma page **Müşteri portalı** approved (2026-10-07): Taleplerim, Yeni talep, Talep detayı (progress, completion note, rating)
- Backend `modules/customers`: customers (role `customer`, joined by invite) report faults as unassigned work orders with source `customer` (urgent = CRITICAL); they see only their own requests in a reduced view (steps with times, team name, completion note, rating), add up to 3 photos until the team is on the way, rate once after completion, and are notified when a team is assigned, on the way, done or the request is cancelled
- Client: customers get their own small app (phone and web, centred column); the company sees a "Müşteri talebi" card (urgency, photos, rating) on the work order
- Demo: `scripts/seed_demo.py add-customer` adds `musteri@bogazici-demo.com.tr`

## Super Admin (branch `feature/work-orders`)
- Figma page **Süper Admin** approved (2026-10-07): company list, company dialog, system health
- Backend `modules/platform`: the platform owner (custom claim `role: super_admin`, granted only with `scripts/make_super_admin.py`) lists companies with counts, suspends / reopens them and changes the plan; no access to work orders, messages, photos or locations
- Client: a super admin without a company gets the Platform shell (Şirketler, Sistem sağlığı)
- New companies start on the `trial` plan; older companies stored as `free` are shown as trial

## Subscriptions (branch `feature/work-orders`)
- Figma frame **Web · Ayarlar · Abonelik** approved (2026-10-07)
- Backend `modules/billing`: Starter / Pro / Enterprise with limits on users (customers excluded), assets and AI questions per day; 14-day trial with Pro limits, then read-only (402) until a plan is chosen. Stripe in test mode only (`sk_test_...`), called over REST; prices are created on first use; the plan changes only from the signed webhook
- Client: Settings → Abonelik for company admins (usage bars, plan cards, Stripe Checkout and billing portal in a new tab, polls until the webhook lands); 402 answers show "plan limit" / "trial ended" messages everywhere
- Local setup: put `FIELDOS_STRIPE_SECRET_KEY=sk_test_...` in `backend/.env`, run `stripe listen --forward-to localhost:8077/v1/billing/webhook` and put the printed `whsec_...` in `FIELDOS_STRIPE_WEBHOOK_SECRET`

- Top bar search (web): work orders on the server, equipment / teams / people filtered in the browser; ↑↓ Enter Esc

- Multi-user end-to-end check against the real Firestore: `PYTHONPATH=. uv run python scripts/e2e_firestore.py` (7 people in parallel on a throwaway company that is deleted afterwards; test-only token verifier, no Firebase Auth accounts)

## Roles and permissions (Phase 1 of the November 2026 extension)
- Figma page **Roller ve yetkiler** approved (2026-11-17): roles list, role editor (permissions + scopes), role assignment, change log
- Backend: `app/core/permissions.py` (34 permissions, scopes all / team / own, built-in presets); every module checks permissions, not role names; `modules/roles` (company roles in `organizations/{org}/roles`, ~30 s cache, owner role `company_admin` locked, "Örnek rollerle başla") and `modules/audit` (append-only change log in `auditLogs`, CSV). Historic role ids resolve to presets, so existing users kept working without new claims. Customer portal access comes with `app: customer`
- Rules: nobody invites into, assigns or builds a role above their own permissions; owner role only by owners; at least one active owner; freezing revokes sessions and logs the reason
- Clients: sidebar pages and Settings sections follow permissions; Settings > Roles and permissions, Change log; colored role picker; invite dialog uses company roles
- Verified: 166 backend tests; live Firestore e2e 62/62 (incl. 16 role checks)

## Employee card and accounts (Phase 2)
- Figma page **Çalışan kartı ve hesaplar** approved (2026-11-17)
- Backend `modules/people`: HR card (work, contact, emergency, identity and documents) with per-section visibility; identity number encrypted (Secret Manager `fieldos-pii-key` -> `FIELDOS_PII_KEY`); documents in the Firestore blob store with expiry alerts; direct accounts with a one-time 72-hour set-password link (`passwordSetups`, hashed tokens)
- Clients: employee detail tabs and card, Add employee (account or invite code), `/sifre/{token}` page (index.html has `<base href="/">`), mobile My details; change log kind `profile`
- No SMTP yet: links are shown to copy (e-mail sending starts when `FIELDOS_SMTP_*` is set)

## Warehouse and stock (Phase 3)
- Figma page **Depo ve stok** approved (2026-11-19)
- Backend `modules/stock`: warehouses (one per vehicle automatically), items, transactional stock levels, moves, requests with partial approval and delivery, materials on work orders with correction, low-stock alerts, monthly consumption (+ CSV); six `stock.*` permissions in the presets
- Clients: Depo page (stock, requests, movements, warehouses, item detail and dialogs), materials on work order detail and on mobile job completion, mobile My vehicle stock and Request material, consumption in Reports
- Verified: 195 backend tests; live Firestore e2e 89/89 (incl. 5 parallel takes)

## Deployed (2026-11-19)
- API: Cloud Run `fieldos-api` (europe-west3), https://fieldos-api-567520241418.europe-west3.run.app — see `docs/DEPLOY.md`
- Web: Firebase Hosting https://fieldos-saha.web.app (noindex)
- Cloud Scheduler `fieldos-tick` every minute -> `/internal/tick`

## Known gaps
- Wizard team ranking uses active load only (no distance; team locations not modeled yet)
- Wizard attachments step is informational (photos are added when completing a job). No drafts
- Completion photos come from the photo picker (no in-app camera yet) and need a connection
- Work order search runs on the server (`searchTokens`, word prefixes without Turkish letters); run `scripts/backfill_search_tokens.py` once for older data
- Notifications: push verified on a phone (Android 14) after the app asks for the notification permission; notifications are written in the language the phone registered with (Turkish / English); the notification icon is the FieldOS "F"; tapping an Android notification opens its job or chat; SLA check runs in-process (Cloud Run with min instances 0 needs Cloud Scheduler instead); iOS push not implemented
- Map: iOS shows a notice instead of a map; wizard has no pin-on-map for addresses the geocoder cannot find; iOS location sharing not implemented
- Dashboard: no org switcher / user card in the sidebar; KPI deltas vs. yesterday and daily targets not shown (no history yet)
- Workforce: a team without open work can be deleted (its vehicles lose the team, its chat leaves the list). Dashboard team cards call the leader (or the first member with a phone number) and open the team chat
- Reports: computed on request (cap 5000 work orders per query); weekly / monthly e-mail reports over SMTP (FIELDOS_SMTP_*) with a CSV attachment
- Assets: photos (also from the phone after scanning) and PDF documents, stored in Firestore in 900 KB chunks (core/blobs.py); iOS has manual code entry only (no scanner); asset location is not on the map
- Messages: text and photos (with caption); the web sidebar shows the unread count; supervisors only get message pushes in chats they took part in
- Times are shown in the organization's current UTC offset (Settings → time zone; offset rather than zone because the web build has no time-zone database)
- Team leaders see and manage their own teams' work plus work without a team (list, detail, dashboard, approvals, reports, map); the team and people directories stay visible to everyone
- Vehicles: technicians see their team's vehicle on the mobile Today tab (Figma: Mobil · Araç ve AI); date alerts are sent to admins, operations managers and the team leader 30 and 7 days ahead and once overdue (checked every 6 hours; preference "Araç tarihleri")
- AI assistant on mobile: supervisors open it from Profil → Zeka (technicians are refused by the server)
- Work order detail (web) has the Figma tabs: Özet, Kontrol listesi, Ekler, Geçmiş, Sohbet (the job's own chat)
- Work order detail: AI summary on request (Özet tab), equipment and its last maintenance in "Konum ve ekipman", source shown as Operasyon / Saha (field fault report) / Müşteri; no map thumbnail yet
- Settings: iOS photo picker not implemented; map markers and popups show initials (photo URLs need the session token, which map popups cannot send)
- Dashboard: "Bakım ve belgeler" card shows overdue / due equipment maintenance and vehicle dates, linked to their pages

## Next
1. SMTP (dedicated Gmail + app password in Secret Manager `fieldos-smtp-password`)
2. Live UI test of Phases 2 and 3 in Chrome
3. Marketing site with SEO on a separate Hosting site; custom domain
4. CI (GitHub Actions: backend tests + lint, client tests) and error tracking (Sentry free tier)
3. Keys when available: Stripe test mode, SMTP, OpenAI
4. iOS build (needs a Mac)
