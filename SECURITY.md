# FieldOS Security

## Authentication
- Firebase Authentication (email/password). Android uses the official Firebase SDK; web and (interim) iOS use the Firebase Auth REST API behind the same `AuthService` interface.
- The backend accepts only Firebase ID tokens (`Authorization: Bearer <token>`), verified with firebase-admin: signature, expiry, audience and revocation (`check_revoked=True`).
- Web session: the refresh token is kept in `localStorage` (same trade-off as the Firebase JS SDK). Mitigation: strict Content Security Policy with no third-party scripts. iOS currently keeps the session in memory only; a Keychain store is a follow-up.
- Auth error messages never reveal whether an account exists (password reset always answers "if this address is registered…").

## Authorization and tenant isolation
- Tenant (`org`) and role (`role`) live in Firebase custom claims and are set only by the backend; clients cannot write claims. Unknown role values are ignored.
- Every endpoint resolves a `Principal` and checks role (`require_roles`) and tenant (`ensure_same_tenant`) itself; nothing relies on the gateway alone.
- Cross-tenant access answers **404**, not 403, so ids from other organizations are not disclosed.
- Firestore Security Rules will enforce the same `organizationId` boundary for any direct client reads (data phase).

## Secrets and configuration
- No secrets in the repository. Backend config comes from environment variables (`FIELDOS_*`, see `backend/.env.example`); production secrets go to the platform secret manager (Cloud Run / Render).
- Firebase client identifiers (API key, app id) are public by design but are still kept out of source: `client/firebase.properties` (untracked) generates `ClientConfig` at build time. The API keys must be restricted in Google Cloud Console (HTTP referrers for web, package + SHA-1 for Android).
- firebase-admin uses Application Default Credentials; service-account keys, if ever needed locally, live outside the repo.

## Transport and platform
- HTTPS only in deployed environments; CORS allow-list from `FIELDOS_CORS_ORIGINS`.
- Android: `allowBackup="false"`, INTERNET permission only.
- Every request carries an `X-Request-ID` (generated if absent) that is written to structured logs.

## Location privacy (live location)
- Shared only while the person is on shift, not on leave, not paused, and has a work order on the way or in progress; the server re-checks every fix and answers 409 otherwise (user decision 2026-10-04)
- Android asks for “while using the app” location after an in-app explanation (Figma: Canlı konum); a foreground service with an ongoing notification reports every 30 s and stops on 409
- Visible to operations managers, company admins and team leaders of the same organization only (`/v1/live`)
- History: `organizations/{org}/locations` with a Firestore TTL on `expireAt` (7 days); only the last position is kept on the member
- Map tiles come from OpenFreeMap (OpenStreetMap data); no positions are sent to third parties. Address geocoding sends the work order address (not people's positions) to OpenStreetMap Nominatim

## Tests
- `backend/tests/test_security.py`: missing/invalid token → 401, role checks → 403, cross-tenant → 404, forged role claim ignored.
- `client/shared/src/commonTest/.../FirebaseRestAuthServiceTest.kt`: error mapping, token refresh, revoked refresh token signs the user out.
