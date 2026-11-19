# FieldOS API

Base URL: local `http://127.0.0.1:8077`, deployed on Cloud Run (TBD). OpenAPI schema at `/docs` and `/openapi.json`.

All endpoints except `/healthz` require `Authorization: Bearer <Firebase ID token>`. Every response carries `X-Request-ID`.

| Method | Path | Auth | Description |
|---|---|---|---|
| GET | `/healthz` | public | Liveness probe |
| GET | `/v1/me` | any signed-in user | Identity as seen by the backend: `uid`, `email`, `organization_id`, `role` (company role id), `role_name`, `app` (`admin` management panel / `field` field app / `customer` portal), `permissions` {key: scope or null}, `super_admin`. An unknown or deleted role gives `role: null` and no permissions |
| POST | `/v1/organizations` | signed-in user without organization | Self-service sign-up: creates the organization, makes the caller `company_admin`, sets custom claims. Body: `name`, `sector`, `team_size` (`1-20`, `21-100`, `101-500`, `500+`), `time_zone`, `admin_name`. 409 if already a member |
| POST | `/v1/organizations/{id}/invites` | `employees.invite` in that org | Creates a single-use invite code (`XXX-XXX-XXX`, 7 days). Body: `email`, `role` (company role id), `team_id?` (the member joins that team on accept) or `team_name?`. The owner role only by an owner; any other role only if the inviter's permissions cover it (403). Unknown role 422 |
| GET | `/v1/invites/{code}` | public | Invite preview before sign-up: `organization_name`, `team_name`, `invited_by`, `role`, `role_name`, `app`, `email`. 404 if unknown, used or expired |
| GET | `/v1/organizations/{id}/invites` | `employees.invite` in that org | Pending, unexpired invites: `code`, `email`, `role`, `role_name`, `team_name`, `expires_at` |
| POST | `/v1/invites/{code}/accept` | signed-in user whose email matches the invite | Body `{display_name}`. Joins the organization with the invited role (and team) and sets custom claims. 404 for a wrong email (does not confirm the code exists) |

### Work orders
| Method | Path | Auth | Description |
|---|---|---|---|
| GET | `/v1/work-orders` | supervisors; technicians see only their own | Paged list ordered by SLA due time. Query: `status` (repeatable), `priority`, `team_id`, `limit` (≤100), `cursor`, `q` (search in number, title, category, address and region; Turkish letters optional; one page, no cursor) → `{items, next_cursor}` |
| POST | `/v1/work-orders` | `company_admin`, `operations_manager`, `team_leader` | Creates `WO-NNNN` (per-organization counter). Starts `ASSIGNED` when a team/assignee is given, else `CREATED`. SLA defaults by priority: CRITICAL 4h, HIGH 8h, MEDIUM 24h, LOW 72h |
| GET | `/v1/work-orders/summary` | as above | Tab counts: `open`, `sla_risk` (open and due within 2 h or overdue), `unassigned`, `pending_review` (technicians: own work only) |
| GET | `/v1/work-orders/{id}` | as above | Single work order (404 if not visible) |
| GET | `/v1/work-orders/{id}/history` | as above | Status / assignment events (audit trail) |
| POST | `/v1/work-orders/{id}/assign` | supervisors | `{team_id?, assignee_ids[], expected_version}`; assignees must be organization members; 409 on version mismatch |
| POST | `/v1/work-orders/{id}/transitions` | technician (own work: ACCEPTED, REJECTED, ON_THE_WAY, IN_PROGRESS, PENDING_REVIEW, BLOCKED) or supervisor | `{to, expected_status?, reason?}`; reason required for REJECTED / BLOCKED / CANCELLED and when sending work back from review (PENDING_REVIEW → IN_PROGRESS); blocked work can resume at ACCEPTED, ON_THE_WAY or IN_PROGRESS; 409 `invalid_transition` or `conflict` (stale `expected_status` from an offline client) |

### Dashboard
| Method | Path | Auth | Description |
|---|---|---|---|
| GET | `/v1/dashboard?period=today\|7d\|30d` | `company_admin`, `operations_manager`, `team_leader` | `user_name`; KPIs `open`, `sla_risk` (+`sla_risk_critical`, due within 2 h), `completed` (period) and `completed_today`, `avg_response_minutes` (created → first accepted), `teams_in_field` / `teams_total` / `teams_available`; `teams` cards (least loaded first: `state`, `current` job, `done_today` / `planned_today`); `pending` decisions (`unassigned` with `suggested_team` — least loaded staffed team in the same region —, `blocked` with the team's reason, `rejected` (team suggestion excludes the team that rejected), `review` with the completion note), most urgent first, max 6. Work refs carry `team_id`; `upkeep` {assets_overdue, assets_due (14 days), vehicles_overdue, vehicles_due (30 days)} for the "Bakım ve belgeler" card |
| GET | `/v1/approvals` | `company_admin`, `operations_manager`, `team_leader` | Every pending decision (same items and order as dashboard `pending`, no limit) plus `counts` (`all`, `review`, `blocked`, `unassigned` — rejected included). Items add `reason_by` (uid), `since` (when the decision started waiting) and, for blocked work, `resume_to` (status it was blocked at) |

Work orders store `acceptedAt` (first acceptance) and `completedAt` for these metrics.

### Notifications and real-time
| Method | Path | Auth | Description |
|---|---|---|---|
| GET | `/v1/notifications?limit=50` | any member | The caller's notifications, newest first, plus `unread`. Types: `assigned`, `sla_warning`, `sla_overdue`, `blocked`, `pending_review`, `critical_unassigned`, `returned`, `cancelled`, `approved` |
| POST | `/v1/notifications/read` | any member | `{ids}`; `null` marks all read |
| GET/PUT | `/v1/me/notification-prefs` | any member | Phone push per group: `assigned`, `sla`, `blocked_review`, `critical_unassigned`, `returned`, `messages` (the notification center always lists everything) |
| POST | `/v1/me/devices`, `/v1/me/devices/remove` | any member | `{token, language}` — register / remove this phone's FCM token (removed on sign-out; dead tokens are dropped when FCM rejects them). `language` (`tr` / `en`, optional) sets the language the user's notifications are written in |
| GET | `/v1/stream` | any member | Server-Sent Events for the caller's organization: `work_order` {id}, `location` {uid}, `notifications` (own only), `message` / `message_read` {conversation_id}. Hints only — clients re-read. Keep-alive comment every 15 s |

Who is notified: assignees on assignment; company admins / operations managers / the work order team's leader on `blocked`, `pending_review`, `critical_unassigned` (critical work order created without a team) and SLA alerts; assignees on SLA alerts, `returned` (sent back from review), `cancelled` and `approved`. The actor is never notified about their own action. The SLA check runs every `FIELDOS_SLA_CHECK_SECONDS` (default 60) and alerts once 30 min before and once when missed. Notifications expire after 30 days (Firestore TTL). Multi-instance deployments set `FIELDOS_REDIS_URL` (e.g. Upstash) so stream events reach every instance.

### Reports
| Method | Path | Auth | Description |
|---|---|---|---|
| GET | `/v1/reports?from=yyyy-MM-dd&to=yyyy-MM-dd&team_id=&region=` | admin, operations manager, team leader | Inclusive days in the organization's time zone (max 366). `summary` and `previous` (same-length period before): `opened`, `completed`, `sla_met_pct` (completed on or before the SLA), `avg_response_minutes` (created → accepted), `avg_completion_minutes` (accepted → completed); `daily` [{date, opened, completed}]; `teams` / `people` [{id, name, completed, sla_met_pct, avg_completion_minutes, blocked (teams: open work blocked now)}]; `categories`, `assets` (work orders per asset excluding maintenance, top 10); `overdue` (open work past its SLA). Computed on request from work orders |

### Assets
| Method | Path | Auth | Description |
|---|---|---|---|
| GET | `/v1/assets` | admin, operations manager, team leader, technician | Every asset with `maintenance` (`ok` / `due` within 14 days / `overdue` / `none`) and `open_work_orders`; clients filter and search |
| POST / PUT | `/v1/assets`, `/v1/assets/{id}` | admin, operations manager | Name, category, status (`active` / `faulty` / `maintenance` / `inactive`), serial, model, address, region, dates (`yyyy-MM-dd`), `maintenance_interval_months` (1–120). Empty next date = last maintenance or installation + interval. The server assigns the QR `code` (`A-XXXXX`) |
| GET | `/v1/assets/{id}`, `/v1/assets/by-code/{code}` | as list | Asset + its work orders (newest first). `by-code` accepts `A-7QK2M` or the QR payload `fieldos:asset:A-7QK2M` |
| POST | `/v1/assets/{id}/maintenance` | admin, operations manager | Opens an unassigned maintenance work order (one at a time, 409 otherwise). Completing it sets last maintenance and moves the next date by the interval |
| POST | `/v1/assets/{id}/faults` | as list | `{description, urgent}` — field fault report: unassigned work order (CRITICAL if urgent, else MEDIUM) for the asset; the asset turns `faulty` |
| GET / PUT | `/v1/asset-categories` | read: as list; write: admin, operations manager | Organization category list |

### Vehicles
| Method | Path | Auth | Description |
|---|---|---|---|
| GET | `/v1/vehicles` | admin, operations manager, team leader, technician | Every vehicle with `team_name` and the nearest of inspection / insurance / next service: `next_due_kind` (`inspection` / `insurance` / `service`), `next_due_at`, `due` (`ok` / `due` within 30 days / `overdue` / `none`; inactive vehicles are never flagged). Clients filter and search |
| POST / PUT | `/v1/vehicles`, `/v1/vehicles/{id}` | admin, operations manager | `plate` (normalized, e.g. `34fos101` → `34 FOS 101`; unique per organization, 409 otherwise), `type` (`van` / `light_commercial` / `pickup` / `crane_truck` / `car` / `other`), `status` (`active` / `in_service` / `faulty` / `inactive`), `make_model`, `year`, `team_id` (a team of the organization or null), `inspection_until`, `insurance_until`, `last_service_at`, `next_service_at` (`yyyy-MM-dd`) |

### AI assistant
| Method | Path | Auth | Description |
|---|---|---|---|
| GET | `/v1/assistant/status` | admin, operations manager, team leader | `{configured, used, limit}` — `configured` is false without `FIELDOS_OPENAI_API_KEY`; `used` / `limit` are today's questions for the organization |
| POST | `/v1/assistant/ask` | admin, operations manager, team leader | `{messages: [{role: user / assistant, content}]}` — the conversation kept by the client (last 12 turns, 2000 characters each; the last turn must be the question). The model may call read-only tools (`work_orders`, `teams`, `people`, `assets`, `vehicles`, `performance`) that go through the regular services with the caller's permissions; it never changes data. Returns `{answer, work_orders (those the answer mentions by number), sources (tools used), as_of, used, limit}`. 429 when the daily limit is reached (the plan's AI questions per day, capped by `FIELDOS_AI_DAILY_LIMIT`, default 200), 503 when not configured, 502 when the provider fails (failed questions are not counted). Nothing of the conversation is stored |
| POST | `/v1/assistant/work-orders/{id}/summary?lang=tr` | supervisors | `{summary, as_of, used, limit}` — one or two sentences from the job, its history and its equipment's earlier work orders; one question of the daily limit, reused until the work order changes |

### Completion report (checklist, photos)
| Method | Path | Auth | Description |
|---|---|---|---|
| GET / PUT | `/v1/checklist-templates` | read: any member; write: admin, operations manager | `{templates: [{category, items (1–30, ≤200 chars), min_photos (0–6)}]}` (≤50, distinct categories). A job uses the template whose category matches its own (case-insensitive), else "Genel". Without saved templates a default "Genel" list applies |
| GET | `/v1/work-orders/{id}/checklist` | whoever may see the job | `{template, report}` — the template that applies and the report so far (`items` [{text, done}], `note`, `photo_ids`, `submitted_by`, `submitted_at`) |
| POST / DELETE | `/v1/work-orders/{id}/photos`, `/v1/work-orders/{id}/photos/{photo_id}` | an assignee, job `IN_PROGRESS` | Raw `image/*` body (≤8 MB); stored as a JPEG of at most 1280 px without metadata; at most 6 per job. Returns the report |
| GET | `/v1/work-orders/{id}/photos/{photo_id}` | whoever may see the job | The photo (`Cache-Control: immutable`) |
| POST | `/v1/work-orders/{id}/complete` | an assignee, job `IN_PROGRESS` | `{checked: [item texts], note}` — every template item ticked and at least `min_photos` photos, else 422; saves the report and moves the job to `PENDING_REVIEW` with the note as reason |

### Customer portal
| Method | Path | Auth | Description |
|---|---|---|---|
| POST | `/v1/customer/requests` | customer | `{title (3–120), description, address, urgent}` — creates an unassigned work order with source `customer` (CRITICAL if urgent, else MEDIUM) |
| GET | `/v1/customer/requests`, `/v1/customer/requests/{id}` | customer (own requests only) | `{id, number, title, description, address, urgent, step, steps [{step, at}], due_at, created_at, team_name, completion_note, photo_ids, rating, comment}`; `step` is `received` / `assigned` / `on_the_way` / `in_progress` / `completed` / `cancelled`. Technicians, chat and field photos are never included |
| POST | `/v1/customer/requests/{id}/photos` | customer | Raw `image/*` body (≤8 MB), up to 3, until the team is on the way |
| POST | `/v1/customer/requests/{id}/rating` | customer | `{stars 1–5, comment}` — once, after completion |
| GET | `/v1/work-orders/{id}/customer` | whoever may see the work order | `{urgent, photo_ids, rating, comment, rated_at}` for customer requests, `null` otherwise |
| GET | `/v1/customer-photos/{id}/{photo_id}` | the customer or whoever may see the work order | Request photo |

### Platform (super admin)
| Method | Path | Auth | Description |
|---|---|---|---|
| GET | `/v1/platform/organizations` | `super_admin` | All companies: `{id, name, sector, team_size, created_at, admin_email, plan, suspended, users, open_work_orders, assets, last_activity}`. Counts only, never company content |
| GET | `/v1/platform/organizations/{id}` | `super_admin` | Same plus `ai_questions_today` |
| PUT | `/v1/platform/organizations/{id}/suspended` | `super_admin` | `{suspended}`; members of a suspended company get 403 `organization_suspended` (checked per request, cached 60 s) |
| PUT | `/v1/platform/organizations/{id}/plan` | `super_admin` | `{plan}`: `trial` / `starter` / `pro` / `enterprise` |
| GET | `/v1/platform/health` | `super_admin` | `[{name, ok, state, detail}]` for api, firestore, auth, push, live, ai; `state` is `ok` / `warning` / `not_configured` / `down` |

### Subscriptions (Stripe test mode)
| Method | Path | Auth | Description |
|---|---|---|---|
| GET | `/v1/billing` | `company_admin` | `{plan, status, trial_ends_at, period_end, cancel_at_period_end, has_payment_method, read_only, configured, test_mode, users, assets, ai_today, limits, plans[]}`; a plan is `{id, price_minor, currency, users, assets, ai_daily}` (`null` = unlimited) |
| POST | `/v1/billing/checkout` | `company_admin` | `{plan}` (`starter` / `pro` / `enterprise`) → `{url}` of Stripe Checkout; `url: null` when a running subscription was switched in place. The plan changes only when the webhook arrives |
| POST | `/v1/billing/portal` | `company_admin` | `{url}` of the Stripe billing portal (invoices, card, cancel); 404 before the first payment |
| POST | `/v1/billing/webhook` | Stripe (`Stripe-Signature`) | `checkout.session.completed`, `customer.subscription.created/updated/deleted` |

Plan limits answer 402 `plan_limit` (invites without customers, new assets) or 429 `limit` (AI questions). After a 14-day trial without a paid plan every write except `/v1/billing`, `/v1/me/*` and `/v1/notifications/*` answers 402 `read_only`.

### Asset photos and documents
| Method | Path | Auth | Description |
|---|---|---|---|
| GET | `/v1/assets/{id}/files` | whoever may see assets | `[{id, name, kind (photo / pdf), size, uploaded_by_name, uploaded_at}]`, newest first |
| POST | `/v1/assets/{id}/files?name=` | photos: whoever may see assets; PDF: admin, operations manager | Raw `image/jpeg`, `image/png` (stored as JPEG) or `application/pdf` (≤ 10 MB); at most 30 files per asset |
| GET | `/v1/assets/{id}/files/{file_id}` | whoever may see assets | The file (photos inline, PDFs as attachment) |
| DELETE | `/v1/assets/{id}/files/{file_id}` | admin, operations manager | |

### Scheduled e-mail reports
| Method | Path | Auth | Description |
|---|---|---|---|
| GET / PUT | `/v1/report-schedule` | admin, operations manager | `{weekly, monthly, recipients (≤ 10), sections: summary / teams / overdue / assets / csv}`; GET adds `last_sent_at, last_sent_count, configured` (false without SMTP) |
| POST | `/v1/report-schedule/sample` | admin, operations manager | Sends the last 7 days now; 503 without SMTP, 502 when the SMTP server refuses |

Weekly reports go out on Monday after 08:00, monthly ones on the 1st after 08:00 (organization time), once each.

### Messages
| Method | Path | Auth | Description |
|---|---|---|---|
| GET | `/v1/conversations` | admin, operations manager, team leader, technician | The caller's chats, most recent first: one per team (`team-{teamId}`, always listed) and one per work order (`wo-{workOrderId}`). Admins / operations managers see every team chat plus the 50 most recently active job chats; others see their teams' chats and their own / their team's open work. Each has `title`, `participants`, `unread` (people's messages only), `last_*`, and the `work_order` summary for job chats |
| GET | `/v1/conversations/{id}/messages?before=&limit=50` | as above (404 if not theirs) | Messages oldest first (`sender_uid` null = system line with `event` {type: created / assigned / status, status, number}), `reads` [{uid, seq}] for receipts, `names` (uid → display name) |
| POST | `/v1/conversations/{id}/photos?caption=` | as below | Raw `image/jpeg` / `image/png` (≤ 8 MB, stored as JPEG); returns the message with `photo_id`. `GET /v1/conversations/{id}/photos/{photo_id}` serves it |
| POST | `/v1/conversations/{id}/messages` | as above | `{text}` (1–2000 chars). Pushes to participants (and supervisors who took part) with `messages` enabled; SSE `message` |
| POST | `/v1/conversations/{id}/read` | as above | Moves the caller's read marker to the newest message |

Work order changes (created, assigned, status) are posted as system lines in the job chat and, except creation, in the team chat.

### Live location and map
| Method | Path | Auth | Description |
|---|---|---|---|
| GET | `/v1/me/location-policy` | any member | `{should_share, reason, interval_seconds: 30, paused_at}`. `reason`: `sharing`, `paused`, `off_shift`, `on_leave`, `no_active_work` (no job on the way / in progress), `not_field_role` |
| POST | `/v1/me/location` | field technician / team leader | `{lat, lng, accuracy_m?, at?}`; stored as the member's last position and in 7-day history. 409 `not_sharing` with `reason` tells the phone to stop; 422 for coordinates out of range or a time more than 2 min ahead / 10 min behind |
| POST | `/v1/me/location/pause` | field technician / team leader | `{paused}`: a break stops sharing until resumed |
| GET | `/v1/live` | `company_admin`, `operations_manager`, `team_leader` | `{members: [{uid, display_name, team_id, lat, lng, accuracy_m, at, stale, paused, current_work_id}], work_orders: [{id, number, title, status, priority, region, address, lat, lng, team_id, assignee_ids, sla_due_at}]}`; positions older than 5 min (or paused) are `stale` |

New work orders without coordinates are geocoded from the address (OpenStreetMap Nominatim, max 1 request/s, cached); failures leave them off the map.

### Settings
| Method | Path | Auth | Description |
|---|---|---|---|
| GET / PUT | `/v1/me/profile` | any organization member | `{uid, display_name, email, role, phone, photo_version, disabled}`; PUT takes `display_name` (2–80) and `phone` (≤30, optional) |
| PUT / DELETE | `/v1/me/photo` | any organization member | Raw `image/*` body (JPG or PNG, ≤5 MB). Cropped square and stored as a 256 px JPEG in Firestore (`organizations/{org}/images/{uid}`); `photo_version` changes on every upload |
| GET | `/v1/members/{uid}/photo?v={photo_version}` | any organization member | The photo; `Cache-Control: immutable`, so clients put the version in the URL |
| GET / PUT | `/v1/organization/settings` | read: any member; write: `settings.org` | `name`, `time_zone` (IANA), `sla_hours` {CRITICAL, HIGH, MEDIUM, LOW} each 1–720, `location_interval_seconds` 15–600, `location_retention_days` 1–90, `logo_version`, read-only `utc_offset_minutes` (the zone's current offset). New work orders and location sharing use these values (cached ~1 minute per instance) |
| GET / PUT / DELETE | `/v1/organization/logo` | read: any member; write: `settings.org` | Same image rules as the profile photo |
| GET | `/v1/admin/users` | `employees.assign_role`, `employees.freeze` or `employees.invite` | `{users: [profile], invites: [{code, email, role, expires_at}]}` |
| PUT | `/v1/admin/users/{uid}/role` | `employees.assign_role` | `{role}` (company role id); updates the Firebase custom claims and the member record. Same rules as invites: the owner role only by an owner, nothing above the caller's own permissions (403); customers and employees do not switch (422). Logged |
| PUT | `/v1/admin/users/{uid}/disabled` | `employees.freeze` | `{disabled, reason?}`; disables the Firebase account and revokes its sessions. Only an owner freezes an owner; nobody changes their own role or access, and the last active owner is kept (422). Logged with the reason |
| DELETE | `/v1/admin/invites/{code}` | `employees.invite` | Cancels a pending invite (logged) |

### Roles and the change log
Every company defines its own roles; the backend checks permissions, never role names. A role is `{id, name, description, color, app, grants}` where `grants` maps a permission key to a scope (`all`, `team`, `own`) for scoped permissions or null. `company_admin` is the built-in owner role ("Şirket sahibi"): every permission, not stored, not editable. The historic role ids (`operations_manager`, `team_leader`, `field_technician`, `customer`) resolve to built-in presets until the company saves its own copy, so existing users keep working without new claims. Customer-portal access comes with `app: customer`, not with a permission. Role changes apply to everyone in the role within ~30 s (per-instance cache, cleared on change).

| Method | Path | Auth | Description |
|---|---|---|---|
| GET | `/v1/permissions` | any member | The catalog: `[{key, group, scoped}]` (labels live in the clients) |
| GET | `/v1/roles` | any member except customers | Owner first, then by name, with `members` (people in the role) and `system` |
| POST | `/v1/roles` | `roles.manage` | Create. Name 1–40, unique per company (409); color 6-digit hex; `app` admin/field/customer; customer roles get no grants. A non-owner cannot create a role with permissions they lack (403). At most 50 roles |
| PUT | `/v1/roles/{id}` | `roles.manage` | Same rules; the owner role 403. Logged with added / removed permissions |
| DELETE | `/v1/roles/{id}` | `roles.manage` | 409 while someone holds the role; the owner role 403 |
| POST | `/v1/roles/examples` | `roles.manage` | "Örnek rollerle başla": adds Operations manager, Team leader, Field technician, Customer if missing |
| GET | `/v1/audit?kind=&actor=&days=30&before=&limit=50` | `audit.view` | Change log, newest first. `kind`: `role`, `assignment`, `account`, `invite`, `profile`. Entries `{id, at, action, kind, actor_uid, actor_name, target, details}`; actions `role.created/updated/deleted/examples`, `user.role`, `user.frozen/unfrozen`, `invite.created/cancelled`, `account.created`, `account.password_link`, `profile.updated` (only which sections changed, never values), `profile.national_id_viewed`, `profile.document_added/opened/deleted`. Append-only |
| GET | `/v1/audit.csv` | `audit.view` | Same filters, CSV with BOM |

### Employee card and accounts
The HR card of a member (Figma: Çalışan kartı ve hesaplar). Sections: `work` (position, department, employee_no, start_date, employment_type `full_time/part_time/contractor/intern`, manager_uid), `contact` (mobile, personal_email, address), `emergency` (name, relation, phone), `sensitive` (national_id, birth_date, license_class). Visibility: work fields need `employees.view` covering the person; contact and emergency need `employees.contact` (scope all / own teams) or being the person; `sensitive` and the document files need `employees.sensitive`. The person sees and edits their own contact and emergency details and sees their own documents. The national id is checked (11 digits, check digits), encrypted at rest (Fernet key `FIELDOS_PII_KEY`) and only the last 3 digits are returned; revealing it is logged.

| Method | Path | Auth | Description |
|---|---|---|---|
| GET | `/v1/people/{uid}` | see above | `{uid, display_name, email, role, work{…, manager_name}, contact, emergency, sensitive{has_national_id, national_id_last3, birth_date, license_class}, documents[{id, title, expires_on, content_type, size, uploaded_at, status}], documents_total/expired/expiring, can{edit_work, edit_contact, edit_sensitive, manage_documents, password_link}}`. Hidden sections are null; `documents` is null for viewers who only get the counts. `status`: `valid`, `expiring` (≤30 days), `expired`, `none` |
| PUT | `/v1/people/{uid}` | per section | Sends any of `work`, `contact`, `emergency`, `sensitive`; each replaces that section. `sensitive.national_id` absent keeps it, `""` clears it. Dates `YYYY-MM-DD`. Changing `contact.mobile` also changes the member's phone |
| POST | `/v1/people/{uid}/national-id` | `employees.sensitive` | `{national_id}` in clear text; logged |
| POST | `/v1/people/{uid}/documents?title=&expires_on=` | `employees.sensitive` | Raw body, `Content-Type` PDF / JPEG / PNG / WebP (415 otherwise), ≤5 MB (413), ≤30 per person. Expiry alerts at 30 and 7 days and when expired go to the person and to holders of `employees.sensitive` |
| GET | `/v1/people/{uid}/documents/{id}` | `employees.sensitive` or the person | The file (`no-store`); opening someone else's document is logged |
| DELETE | `/v1/people/{uid}/documents/{id}` | `employees.sensitive` | 204 |
| POST | `/v1/organizations/{orgId}/accounts` | `employees.invite` | Direct account: `{display_name, email, role, phone?, team_id?, position?, department?, send_email}`. Same role rule as invites (nobody gives more than they have); customer roles 422 (they use invite codes); e-mail already registered 409 `email_taken`; plan limit 402. Returns `{uid, link, expires_at, emailed}`: a one-time password set-up link valid 72 hours |
| POST | `/v1/people/{uid}/password-link` | `employees.invite` | New link `{send_email}`; earlier unused links stop working |
| GET | `/v1/password-setup/{token}` | none (the link is the credential) | `{email, display_name, organization_name, expires_at}`; 410 when used, replaced or expired |
| POST | `/v1/password-setup/{token}` | none | `{password}`: at least 8 characters with a letter and a digit (422 `weak_password`). Returns `{email}` so the client can sign in; the link then answers 410 |

### Warehouse and stock
Figma: Depo ve stok. Warehouses are `main`, `site` or `vehicle`; every vehicle gets its own warehouse automatically (named by plate, following the vehicle's team). Stock levels change only through moves, applied in one Firestore transaction (parallel takes cannot go below zero: 409 `insufficient` with `item`, `warehouse_id`, `available`). Permissions: `stock.view` (scope `all`, or `team` / `own`: fixed warehouses plus the vehicles of the person's teams), `stock.manage`, `stock.request`, `stock.approve`, `stock.use`, `stock.count`. Falling below an item's critical level for a warehouse notifies the warehouse manager and holders of `stock.manage` once until the level recovers (type `stock_low`).

| Method | Path | Auth | Description |
|---|---|---|---|
| GET | `/v1/stock/summary` | `stock.view` | `{critical, empty, pending_requests, month_consumption, stock_value}` (consumption only for `all` scope or `reports.view`) |
| GET | `/v1/stock/items` | `stock.view` | Items with `levels {warehouse_id: qty}` (visible warehouses), `total`, `min_total`, `status` (`ok`, `low` ≤25% above, `critical`, `empty`, `none`) |
| POST / PUT | `/v1/stock/items`, `/v1/stock/items/{id}` | `stock.manage` | `{code (unique, A-Z 0-9 . _ -), name, category, unit (adet, m, kg, lt, rulo, paket, kutu, set), unit_price?, min_levels {warehouse_id: n}, active}` |
| GET | `/v1/stock/items/{id}` | `stock.view` | `{item, moves[]}` (last 50 in visible warehouses) |
| GET | `/v1/stock/warehouses` | `stock.view` | With `items` (kinds in stock), `value`, `critical` |
| POST / PUT | `/v1/stock/warehouses`, `/v1/stock/warehouses/{id}` | `stock.manage` | `{name, kind main/site, manager_uid?, location, active}`; vehicle warehouses only take a manager |
| POST | `/v1/stock/moves` | `stock.manage` (`count`: `stock.count`) | `{kind receipt/issue/transfer/count, warehouse_id, to_warehouse_id?, doc_no?, note, lines[{item_id, qty, unit_price?}]}`. Count lines are the counted amounts; the difference is stored. A receipt price becomes the item's price |
| GET | `/v1/stock/moves?item_id=&limit=` | `stock.view` | Newest first |
| GET | `/v1/stock/requests?status=` | `stock.view` | Approvers see all, others their own |
| POST | `/v1/stock/requests` | `stock.request` | `{source_warehouse_id (not a vehicle), target_warehouse_id? (default: the requester's or the work order's team vehicle), work_order_id?, note, lines}`; numbered `T-0001` |
| POST | `/v1/stock/requests/{id}/decision` | `stock.approve` | `{approve, deliver, note, lines[{item_id, qty}]}` — lower amounts approve partly; `deliver` transfers source → target at once |
| POST | `/v1/stock/requests/{id}/deliver` / `cancel` | `stock.approve` / the requester | Deliver an approved request; cancel your own pending one |
| GET | `/v1/work-orders/{id}/materials` | sees the work order | `[{item_id, name, unit, qty, unit_price, warehouse_id}]` |
| POST | `/v1/work-orders/{id}/materials` | `stock.use` | `{warehouse_id?, lines}` — used amounts out of the team's vehicle |
| PUT | `/v1/work-orders/{id}/materials` | `stock.approve` or `workorders.approve` | Sets the used amounts; differences go back to / come out of the same warehouse |
| GET | `/v1/stock/consumption?month=YYYY-MM&group=item/team/work_order` (+ `.csv`) | `stock.view` all or `reports.view` | `[{key, label, qty, unit, work_orders, value, previous_value, top_team}]` |

### Workforce
| Method | Path | Auth | Description |
|---|---|---|---|
| GET | `/v1/members` | any organization member | Members with `skills`, `schedule` (7 days, Monday first, `{start,end}` or null; empty = always on shift), `availability` (`schedule`/`leave`/`sick`) + `availability_until`, `team_id`, `active_work_orders` and computed `presence` (`in_field`, `available`, `off_shift`, `on_leave`, `sick`) in the organization's time zone |
| GET | `/v1/members/{uid}` | any organization member | `{member, week: {completed, active, avg_completion_minutes, sla_met_ratio}, history: [10 latest work orders]}` |
| PATCH | `/v1/members/{uid}` | `company_admin`, `operations_manager` | Any of `skills` (from the organization list), `schedule`, `availability`, `availability_until` |
| GET | `/v1/skills` | any organization member | Organization skill list |
| PUT | `/v1/skills` | `company_admin`, `operations_manager` | Replaces the list (trimmed, de-duplicated, sorted; ≤50) |
| GET | `/v1/teams` | any organization member | Teams sorted by active work order load (least busy first): `id`, `name`, `region`, `skills`, `leader_uid`, `member_uids`, `active_work_orders` |
| POST | `/v1/teams` | `company_admin`, `operations_manager` | Creates a team; members must belong to the organization, skills must be in the list. A person is in one team: selecting them moves them from their previous team |
| PUT | `/v1/teams/{id}` | `company_admin`, `operations_manager` | Replaces a team (same rules) |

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
