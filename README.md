# FieldOS

**Field operations management for utilities and service companies.**
Work orders with SLA tracking, teams and technicians in the field, live location, equipment and
vehicles, warehouse and stock, approvals, messaging, reports, an AI assistant and a customer
portal: in one product, on the web, Android and iOS.

**Live app:** https://fieldos-saha.web.app · **Website:** https://fieldos-tr.web.app

![Dashboard](docs/images/web-dashboard.png)

---

## Contents

- [What it does](#what-it-does)
- [Screens](#screens)
- [Who uses it](#who-uses-it)
- [Architecture](#architecture)
- [Tech stack](#tech-stack)
- [Data model](#data-model)
- [Security and personal data](#security-and-personal-data)
- [Repository layout](#repository-layout)
- [Running locally](#running-locally)
- [Tests](#tests)
- [Deployment](#deployment)

## What it does

| Area | Highlights |
|---|---|
| **Work orders** | Seven-step creation wizard, priorities and SLA targets per company, team suggestion by load, lifecycle *assigned → accepted → on the way → in progress → review → done*, blocking with a reason, send-back and approval, full history |
| **Field work** | Technicians see only their jobs, accept and start them, complete with a checklist, photos and the materials they used; works offline and syncs when the connection returns |
| **Dashboard and map** | KPIs (open work, SLA risk, completed today, response time), team cards, "waiting for you" decisions, live map of teams and jobs with MapLibre |
| **Teams and people** | Teams with leaders, skills, weekly working hours, leave and sick days, presence (in the field, available, off shift) |
| **Employee card** | Work details, contact, emergency contact, identity and documents with expiry alerts; every section follows permissions |
| **Accounts** | Invite codes, or accounts created directly with a one-time set-password link; freezing an account revokes its sessions |
| **Roles and permissions** | Each company builds its own roles from 40 permissions, some scoped to *all / own team / own*; a change log records every change |
| **Equipment** | Asset register with QR codes, maintenance dates, photos and PDF documents, fault reports from the field |
| **Vehicles** | Vehicles per team with inspection, insurance and service dates and alerts 30 and 7 days ahead |
| **Warehouse and stock** | Main and site depots plus one warehouse per vehicle, item catalog, receipts, transfers, stock counts, material requests with partial approval, materials used on jobs, low-stock alerts, monthly consumption |
| **Messaging and notifications** | Team and job chats with photos, in-app and push notifications in the user's language, live updates without refreshing |
| **Reports** | Throughput, SLA compliance, team performance, overdue work, CSV export and weekly or monthly e-mail reports |
| **AI assistant** | Answers questions about the company's own data ("which teams are overloaded today?") through safe, read-only tools |
| **Customer portal** | Customers report faults and follow their requests |
| **Platform** | Super admin for companies, plans and suspension; subscriptions with Stripe |

## Screens

| Operations map | Work order |
|---|---|
| ![Operations map](docs/images/web-operations-map.png) | ![Work order detail](docs/images/web-work-order.png) |

| Warehouse and stock | Employee card |
|---|---|
| ![Stock](docs/images/web-stock.png) | ![Employee card](docs/images/web-employee-card.png) |

| Role editor |
|---|
| ![Role editor](docs/images/web-role-editor.png) |

| Mobile · Today | Mobile · Complete job | Mobile · My vehicle stock |
|---|---|---|
| ![Today](docs/images/mobile-today.png) | ![Complete job](docs/images/mobile-complete-job.png) | ![Vehicle stock](docs/images/mobile-vehicle-stock.png) |

## Who uses it

The same client shows a different app depending on the person's role:

| App | Typical roles | What they do |
|---|---|---|
| **Management panel** (web, tablet) | Owner, operations manager, team leader, HR | Plan and assign work, approve, watch the map and the dashboard, manage people, stock and settings |
| **Field app** (phone) | Technician | Today's jobs, navigation, checklists and photos, materials, vehicle stock, chat |
| **Customer portal** | Customer | Report a fault, follow its status |

Roles are not hard-coded: the server checks permissions only, so a company can create roles such as
"Warehouse keeper" or "HR specialist" with exactly the permissions they need.

## Architecture

```
┌──────────────────────────────┐        HTTPS + Firebase ID token        ┌──────────────────────────────┐
│ Client (Compose Multiplatform)│ ─────────────────────────────────────▶ │ API (FastAPI on Cloud Run)    │
│ Android · iOS · Web (Wasm)   │ ◀──────── JSON · Server-Sent Events ─── │ modular monolith              │
└──────────────┬───────────────┘                                          └───────┬──────────────┬───────┘
               │ sign-in                                                          │ firebase-admin │
               ▼                                                                  ▼                ▼
      Firebase Authentication                                              Cloud Firestore    Firebase Cloud
                                                                           (all tenant data)  Messaging (push)
                                     Cloud Scheduler ── every minute ──▶ /internal/tick
                                     (SLA alerts, scheduled reports, expiry alerts)
```

### Backend: modular monolith

`backend/app/main.py` wires one FastAPI app from independent modules. Every module has the same
shape:

- `service.py`: business rules, no web framework code
- `repository.py`: a `Protocol` with a Firestore implementation and an in-memory one for tests
- `api.py`: the HTTP layer with Pydantic models

Services get their collaborators as plain callables, so the whole API runs on in-memory
repositories in tests and on Firestore in production.

| Module | Responsibility |
|---|---|
| `identity`, `organizations` | Signed-in user, companies, invites, membership |
| `roles`, `audit` | Company-defined roles and permissions; append-only change log |
| `people` | Employee card, documents, direct accounts, one-time set-password links |
| `workforce` | Members, schedules, availability, teams, skills |
| `workorders`, `inspections` | Work order lifecycle and SLA; checklists and completion reports |
| `location`, `dashboard`, `reports` | Live positions and map; KPIs; reports and scheduled e-mail reports |
| `notifications`, `messaging` | In-app and push notifications; team and job chats |
| `assets`, `vehicles`, `stock` | Equipment and files; vehicles and date alerts; warehouses and stock |
| `customers`, `platform`, `billing` | Customer portal; platform administration; subscriptions |
| `assistant` | AI assistant answering from company data through tools |

Shared pieces live in `backend/app/core`: token verification and the `Principal`
(`security.py`), the permission catalog and presets (`permissions.py`), file storage in Firestore
chunks (`blobs.py`), real-time fan-out (`realtime.py`), mail and configuration.

Key design decisions:

- **Multi-tenancy.** Every document lives under `organizations/{orgId}/…`. The organization comes
  from the verified token's custom claims, never from the request body.
- **Permissions, not role names.** Modules call `principal.can("stock.approve")` or
  `principal.scope("workorders.view")`. Nobody can hand out a role stronger than their own.
- **Transactions where it matters.** Stock levels, request numbers and one-time links change in
  Firestore transactions, so parallel users cannot oversell stock or reuse a link.
- **Live updates.** Changes are pushed to open clients over Server-Sent Events; Redis can fan
  them out across instances, a single instance works without it.
- **Low running cost.** Cloud Run scales to zero, Firestore holds files in chunks (no Cloud
  Storage bucket), periodic work runs from Cloud Scheduler instead of an always-on worker.

### Client: Compose Multiplatform

All screens and logic are in `client/shared/src/commonMain`, organized by feature
(`feature/workorders`, `feature/stock`, `feature/workforce`, …) on top of `core/` (API clients,
session, offline queue, network) and `designsystem/` (tokens and components that mirror the Figma
design system). Platform code is limited to `expect`/`actual` pieces such as push, location, file
pickers, QR scanning and maps.

- ViewModels expose `StateFlow` state; Koin provides dependencies
- A single Ktor client adds the Firebase ID token, refreshes it on 401 and reads Server-Sent Events
- The web app is a Kotlin/Wasm build served by Firebase Hosting
- Window size classes switch between the management shell (sidebar) and the phone shell (tabs)
- Turkish and English, chosen per device

## Tech stack

| Layer | Technology |
|---|---|
| Client | Kotlin 2.4, Compose Multiplatform 1.12, Ktor 3.6, Koin 4.2, kotlinx.serialization, kotlinx.datetime |
| Web | Kotlin/Wasm, MapLibre GL JS |
| Backend | Python 3.12, FastAPI, Pydantic, firebase-admin, uv, Ruff, pytest |
| Data and auth | Cloud Firestore, Firebase Authentication, Firebase Cloud Messaging |
| Hosting | Cloud Run (API), Firebase Hosting (web), Cloud Scheduler, Secret Manager, Artifact Registry, Cloud Build |
| Design | Figma design system (IBM Plex Sans / Mono, navy and stone palette) |

## Data model

All tenant data sits under one organization document:

```
organizations/{orgId}
├── members/{uid}            name, role, phone, schedule, availability, skills
├── roles/{roleId}           name, color, app, permissions with scopes
├── auditLogs/{id}           who changed which role, account or card, and when
├── teams/{teamId}           leader, members, region, skills
├── workOrders/{id}          status, priority, SLA, location, team, assignees, history
├── profiles/{uid}           employee card (identity number encrypted)
├── profileDocuments/{id}    employee documents and expiry dates
├── assets/{id}, vehicles/{id}
├── warehouses/{id}, stockItems/{id}, stockLevels/{wh__item}, stockMoves/{id}, stockRequests/{id}
├── conversations/{id}/messages/{id}
├── notifications/{id}
└── blobs/{key}/chunks/{n}   photos and files in ≤900 KB chunks
```

## Security and personal data

- Every request carries a Firebase ID token, verified for signature, expiry and revocation
- Tenancy is enforced on the server from token claims; Firestore is closed to direct client access
- Identity numbers are encrypted at rest with a key held in Secret Manager; only the last digits
  are shown, and revealing one is written to the change log
- Contact details and documents follow per-section permissions; opening someone else's document is
  logged
- Set-password links are random, stored only as a hash, valid for 72 hours and usable once
- No secret lives in this repository: see `backend/.env.example` and
  `client/firebase.properties.example`

More in [`SECURITY.md`](SECURITY.md).

## Repository layout

| Path | Contents |
|---|---|
| `backend/` | FastAPI API, tests, Dockerfile, maintenance and end-to-end scripts |
| `client/` | Kotlin Multiplatform project: `shared/` (UI and logic), `androidApp/`, `iosApp/`, `webApp/` |
| `site/` | Marketing site: content (`content.py`), generator (`build.py`), styles and images; output in `site/dist` |
| `docs/` | Deployment guide, information architecture, user journeys, screenshots |
| `API.md` | Every endpoint with its permission and payload |
| `SECURITY.md` | Authentication, tenancy, permissions, personal data |
| `DESIGN_SYSTEM.md` | Design tokens and components |
| `FEATURES.md`, `CURRENT_STATE.md` | Product scope and what is built |
| `firebase.json`, `firestore.rules`, `firestore.indexes.json` | Hosting and Firestore configuration |

## Running locally

**Backend**

```bash
cd backend
uv sync
cp .env.example .env          # fill in your own Firebase project and keys
uv run uvicorn app.main:create_app --factory --reload --port 8000
```

**Client**

```bash
cd client
cp firebase.properties.example firebase.properties   # Firebase web config and the API address
./gradlew :webApp:wasmJsBrowserDevelopmentRun         # web
./gradlew :androidApp:installDebug                    # Android
# iOS: open client/iosApp in Xcode
```

## Tests

```bash
cd backend
uv run pytest                  # API and business rules on in-memory repositories
uv run ruff check app tests
PYTHONPATH=. uv run python scripts/e2e_firestore.py   # multi-user scenario on a real Firestore project
```

The end-to-end script creates a throwaway company, runs seven people in parallel through every
module (including parallel stock withdrawals and one-time links) and deletes what it created.

## Deployment

| Part | Where | Address |
|---|---|---|
| Web app | Firebase Hosting | **https://fieldos-saha.web.app** |
| Marketing site | Firebase Hosting (second site) | **https://fieldos-tr.web.app** |
| API | Cloud Run, `europe-west3` | container image built with Cloud Build, stored in Artifact Registry |
| Periodic jobs | Cloud Scheduler | calls the API every minute |
| Secrets | Secret Manager | encryption key, scheduler secret |

Marketing site: `backend/.venv/Scripts/python site/build.py` then `firebase deploy --only hosting:site`.

Step-by-step commands are in [`docs/DEPLOY.md`](docs/DEPLOY.md).

## License

Proprietary. All rights reserved.
