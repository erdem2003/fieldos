# FieldOS

Field operations management for utilities and service companies: work orders with SLA tracking,
teams and technicians in the field, live location, equipment and vehicles, warehouse and stock,
approvals, messaging, reports, an AI assistant and a customer portal.

One Kotlin Multiplatform client (Android, iOS, web) talks to one Python API. Firebase handles
sign-in and data; the API runs on Google Cloud Run.

```
┌──────────────────────────────┐        HTTPS + Firebase ID token        ┌─────────────────────────────┐
│  Client (Compose Multiplatform)│ ─────────────────────────────────────▶ │  API (FastAPI, Cloud Run)    │
│  Android · iOS · Web (Wasm)  │ ◀───────── JSON · Server-Sent Events ── │  modular monolith            │
└──────────────┬───────────────┘                                          └──────┬──────────────┬───────┘
               │ sign-in (Firebase Auth)                                         │ firebase-admin │
               ▼                                                                 ▼                ▼
        Firebase Authentication                                           Cloud Firestore   Firebase Cloud
                                                                          (all tenant data)   Messaging (push)
```

## Repository layout

| Path | What it is |
|---|---|
| `backend/` | FastAPI API (Python 3.12, `uv`), tests, Dockerfile, maintenance scripts |
| `client/` | Kotlin Multiplatform project: `shared/` (all UI and logic), `androidApp/`, `iosApp/`, `webApp/` |
| `docs/` | Deployment guide, information architecture, user journeys |
| `API.md` | Every endpoint, its permission and payload |
| `SECURITY.md` | Authentication, tenancy, permissions, personal data |
| `DESIGN_SYSTEM.md` | Design tokens and components (mirrored by `FosTheme` in code) |
| `FEATURES.md`, `CURRENT_STATE.md` | Product scope and what is built |
| `firebase.json`, `firestore.rules`, `firestore.indexes.json` | Hosting and Firestore configuration |

## Architecture

### Backend — modular monolith

`backend/app/main.py` wires one FastAPI app from independent modules. Each module has the same
shape: `service.py` (business rules, no framework code), `repository.py` (a `Protocol` with a
Firestore and an in-memory implementation) and `api.py` (HTTP layer, Pydantic models). Services
receive their collaborators as plain callables, so tests run the whole API on in-memory
repositories.

| Module | Responsibility |
|---|---|
| `identity`, `organizations` | Who is signed in, companies, invites, membership |
| `roles`, `audit` | Company-defined roles and permissions; append-only change log |
| `people` | Employee card (work, contact, emergency, identity and documents), direct accounts, one-time set-password links |
| `workforce` | Members, schedules, availability, teams, skills |
| `workorders`, `inspections` | Work order lifecycle and SLA, checklists and completion reports |
| `location`, `dashboard`, `reports` | Live positions and map, KPIs, reports and scheduled e-mail reports |
| `notifications`, `messaging` | In-app and push notifications, team and job chats |
| `assets`, `vehicles`, `stock` | Equipment with files, vehicles with date alerts, warehouses and stock |
| `customers`, `platform`, `billing` | Customer portal, platform administration, subscriptions |
| `assistant` | AI assistant that answers from company data through tools |

Core pieces live in `backend/app/core`: token verification and the `Principal`
(`security.py`), the permission catalog (`permissions.py`), file storage in Firestore chunks
(`blobs.py`), real-time fan-out (`realtime.py`), mail and settings.

**Multi-tenancy.** Every document lives under `organizations/{orgId}/…`. The organization comes
from the verified token's custom claims, never from the request body.

**Permissions.** Each company defines its own roles; a role is a set of permissions, some with a
scope (`all`, `team`, `own`). Modules check permissions, never role names. Nobody can hand out a
role stronger than their own. Built-in presets (owner, operations manager, team leader,
technician, customer) seed new companies.

**Consistency.** Stock levels, request numbers and one-time links change inside Firestore
transactions, so concurrent users cannot oversell stock or reuse a link.

**Background work.** Cloud Scheduler calls `POST /internal/tick` every minute (protected by a
shared secret) for SLA alerts, scheduled reports, vehicle and document expiry alerts.

### Client — Compose Multiplatform

All screens and logic are in `client/shared/src/commonMain`, organized by feature
(`feature/workorders`, `feature/stock`, …) on top of `core/` (API clients, session, network) and
`designsystem/` (tokens and components). Platform code is limited to `expect`/`actual` pieces such
as push, location, file pickers and maps.

- UI: Compose Multiplatform with Material 3 primitives and the FieldOS design system
- State: ViewModels with `StateFlow`; dependency injection with Koin
- Network: Ktor client with JSON, automatic token refresh and Server-Sent Events for live updates
- Web: Kotlin/Wasm build served by Firebase Hosting; the map uses MapLibre GL
- Apps by role: management panel (web/tablet), field app (phone) and customer portal

### Data protection

- Firebase ID tokens are verified on every request (signature, expiry, revocation)
- Identity numbers are encrypted at rest with a key held in Secret Manager; only the last digits are shown, and revealing one is logged
- Contact details and documents follow per-section permissions; opening someone else's document is logged
- Secrets are never in the repository: see `backend/.env.example` and `client/firebase.properties.example`

## Running locally

**Backend**

```bash
cd backend
uv sync
cp .env.example .env          # fill in your own values
uv run uvicorn app.main:create_app --factory --reload --port 8000
```

**Client**

```bash
cd client
cp firebase.properties.example firebase.properties   # your Firebase web config and API URL
./gradlew :webApp:wasmJsBrowserDevelopmentRun         # web
./gradlew :androidApp:installDebug                    # Android
# iOS: open client/iosApp in Xcode
```

## Tests

```bash
cd backend
uv run pytest              # unit and API tests on in-memory repositories
uv run ruff check app tests
PYTHONPATH=. uv run python scripts/e2e_firestore.py   # multi-user scenario against a real Firestore project
```

The end-to-end script creates a throwaway company, runs several users in parallel through every
module and deletes what it created.

## Deployment

API on Cloud Run (Docker image built with Cloud Build), web on Firebase Hosting, periodic jobs on
Cloud Scheduler, secrets in Secret Manager. Step by step: [`docs/DEPLOY.md`](docs/DEPLOY.md).

## License

Proprietary. All rights reserved.
