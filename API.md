# FieldOS API

Base URL: local `http://127.0.0.1:8077`, deployed on Cloud Run (TBD). OpenAPI schema at `/docs` and `/openapi.json`.

All endpoints except `/healthz` require `Authorization: Bearer <Firebase ID token>`. Every response carries `X-Request-ID`.

| Method | Path | Auth | Description |
|---|---|---|---|
| GET | `/healthz` | public | Liveness probe |
| GET | `/v1/me` | any signed-in user | Identity as seen by the backend: `uid`, `email`, `organization_id`, `role` |
| POST | `/v1/organizations` | signed-in user without organization | Self-service sign-up: creates the organization, makes the caller `company_admin`, sets custom claims. Body: `name`, `sector`, `team_size` (`1-20`, `21-100`, `101-500`, `500+`), `time_zone`, `admin_name`. 409 if already a member |
| POST | `/v1/organizations/{id}/invites` | `company_admin`, `operations_manager` of that org | Creates a single-use invite code (`XXX-XXX-XXX`, 7 days). Body: `email`, `role`, `team_name?`. Operations managers cannot invite admins; nobody can invite `super_admin` |
| GET | `/v1/invites/{code}` | public | Invite preview before sign-up: `organization_name`, `team_name`, `invited_by`, `role`, `email`. 404 if unknown, used or expired |
| POST | `/v1/invites/{code}/accept` | signed-in user whose email matches the invite | Joins the organization with the invited role and sets custom claims. 404 for a wrong email (does not confirm the code exists) |

### Work orders
| Method | Path | Auth | Description |
|---|---|---|---|
| GET | `/v1/work-orders` | supervisors; technicians see only their own | Paged list ordered by SLA due time. Query: `status` (repeatable), `priority`, `team_id`, `limit` (≤100), `cursor` → `{items, next_cursor}` |
| POST | `/v1/work-orders` | `company_admin`, `operations_manager`, `team_leader` | Creates `WO-NNNN` (per-organization counter). Starts `ASSIGNED` when a team/assignee is given, else `CREATED`. SLA defaults by priority: CRITICAL 4h, HIGH 8h, MEDIUM 24h, LOW 72h |
| GET | `/v1/work-orders/summary` | as above | Tab counts: `open`, `sla_risk` (open and due within 2 h or overdue), `unassigned`, `pending_review` (technicians: own work only) |
| GET | `/v1/work-orders/{id}` | as above | Single work order (404 if not visible) |
| GET | `/v1/work-orders/{id}/history` | as above | Status / assignment events (audit trail) |
| POST | `/v1/work-orders/{id}/assign` | supervisors | `{team_id?, assignee_ids[], expected_version}`; assignees must be organization members; 409 on version mismatch |
| POST | `/v1/work-orders/{id}/transitions` | technician (own work: ACCEPTED, REJECTED, ON_THE_WAY, IN_PROGRESS, PENDING_REVIEW, BLOCKED) or supervisor | `{to, expected_status?, reason?}`; reason required for REJECTED / BLOCKED / CANCELLED; 409 `invalid_transition` or `conflict` (stale `expected_status` from an offline client) |

### Workforce
| Method | Path | Auth | Description |
|---|---|---|---|
| GET | `/v1/members` | any organization member | Members for name display: `uid`, `display_name`, `email`, `role` |
| GET | `/v1/teams` | any organization member | Teams sorted by active work order load (least busy first): `id`, `name`, `region`, `skills`, `leader_uid`, `member_uids`, `active_work_orders` |
| POST | `/v1/teams` | `company_admin`, `operations_manager` | Creates a team; members must belong to the organization |

Errors carry `{"detail": {"code": "...", "message": "..."}}`; unhandled errors return 500 with `request_id`.

After `POST /v1/organizations` or an accepted invite the client must refresh its ID token (`forceRefresh`) to receive the new `org` / `role` claims.

## End-to-end check
`PYTHONPATH=. uv run python scripts/e2e_onboarding.py <web-api-key>` runs sign-up → organization → invite → join against the real Firebase project and deletes everything it created.

## Errors
| Status | Meaning |
|---|---|
| 401 | Missing, invalid, expired or revoked token |
| 403 | Signed in but lacking the role, or not a member of an organization |
| 404 | Not found — also returned for resources of another organization |

## Running locally
```bash
cd backend
uv sync
uv run uvicorn app.main:create_app --factory --port 8077
uv run pytest
```
