# Deploying FieldOS

Production layout, chosen for low cost (no Kubernetes, free tiers first):

| Part | Where | Notes |
|---|---|---|
| API (FastAPI) | Cloud Run `fieldos-api`, region `europe-west3` | Docker image from `backend/Dockerfile`, one instance (in-process SSE broker) |
| Image store | Artifact Registry `fieldos` | Cloud Build builds the image, no local Docker needed |
| Background checks | Cloud Scheduler `fieldos-tick`, every minute | `POST /internal/tick` with the `X-Cron-Secret` header |
| Web app | Firebase Hosting, target `app` | Static Wasm build, `noindex` |
| Data / sign-in | Firestore + Firebase Auth (`fieldos-saha`) | Already live |
| Secrets | Secret Manager | Cron secret, OpenAI, Stripe, SMTP |

Region `europe-west3` (Frankfurt) matches the Firestore location.

## 0. One-time setup

```sh
gcloud auth login
gcloud config set project fieldos-saha
# Billing must be linked (Cloud Run, Build and Scheduler stay within the free tier at this size).
gcloud services enable run.googleapis.com artifactregistry.googleapis.com cloudbuild.googleapis.com \
  cloudscheduler.googleapis.com secretmanager.googleapis.com
```

Service account for the API, with only what it uses (Firestore, Auth custom claims / disabling users, FCM):

```sh
gcloud iam service-accounts create fieldos-api --display-name="FieldOS API"
SA=fieldos-api@fieldos-saha.iam.gserviceaccount.com
for role in roles/datastore.user roles/firebaseauth.admin roles/firebasecloudmessaging.admin; do
  gcloud projects add-iam-policy-binding fieldos-saha --member="serviceAccount:$SA" --role="$role"
done
gcloud artifacts repositories create fieldos --repository-format=docker --location=europe-west3
```

Secrets (the value is read from stdin, so it does not land in shell history as an argument):

```sh
python -c "import secrets; print(secrets.token_urlsafe(32), end='')" | gcloud secrets create fieldos-cron-secret --data-file=-
# Optional, when the keys exist:
#   printf '%s' 'sk-...'      | gcloud secrets create fieldos-openai-key  --data-file=-
#   printf '%s' 'sk_test_...' | gcloud secrets create fieldos-stripe-key  --data-file=-
#   printf '%s' 'whsec_...'   | gcloud secrets create fieldos-stripe-webhook --data-file=-
#   printf '%s' '...'         | gcloud secrets create fieldos-smtp-password --data-file=-
for s in fieldos-cron-secret; do
  gcloud secrets add-iam-policy-binding $s --member="serviceAccount:$SA" --role=roles/secretmanager.secretAccessor
done
```

## 1. API on Cloud Run

Build the image in the cloud (uses `backend/Dockerfile`):

```sh
IMAGE=europe-west3-docker.pkg.dev/fieldos-saha/fieldos/api:$(git rev-parse --short HEAD)
gcloud builds submit backend --tag "$IMAGE" --region=europe-west3
```

`backend/.gcloudignore` uploads only `Dockerfile`, `pyproject.toml`, `uv.lock` and `app/`; check with
`gcloud meta list-files-for-upload backend` that no credentials file goes along.

Deploy:

```sh
gcloud run deploy fieldos-api --image "$IMAGE" --region europe-west3 \
  --service-account "$SA" --allow-unauthenticated \
  --min-instances 0 --max-instances 1 --cpu 1 --memory 512Mi --timeout 3600 --concurrency 80 \
  --set-env-vars "^@^FIELDOS_ENVIRONMENT=production@FIELDOS_SLA_CHECK_SECONDS=0@FIELDOS_CORS_ORIGINS=https://fieldos-saha.web.app,https://fieldos-saha.firebaseapp.com@FIELDOS_APP_URL=https://fieldos-saha.web.app" \
  --set-secrets "FIELDOS_CRON_SECRET=fieldos-cron-secret:latest"
```

- `^@^` switches the list separator to `@`, because the CORS value itself contains commas.

- `--max-instances 1`: live updates (SSE) use an in-process broker. More instances need `FIELDOS_REDIS_URL`.
- `--timeout 3600`: SSE streams stay open up to an hour; the client reconnects.
- `FIELDOS_SLA_CHECK_SECONDS=0`: no in-process loop; Cloud Scheduler drives the checks.
- Add `--set-secrets` / `--set-env-vars` entries for OpenAI, Stripe and SMTP when they are set up
  (`FIELDOS_OPENAI_API_KEY`, `FIELDOS_STRIPE_SECRET_KEY`, `FIELDOS_STRIPE_WEBHOOK_SECRET`, `FIELDOS_SMTP_HOST`,
  `FIELDOS_SMTP_PORT`, `FIELDOS_SMTP_USER`, `FIELDOS_SMTP_PASSWORD`, `FIELDOS_SMTP_FROM`).

Check: `curl https://<service-url>/health` returns `{"status":"ok"}`. Use `/health`, not `/healthz`: Cloud Run's
front end reserves some paths ending in `z` and answers them itself with a 404. On Windows, `curl` may need
`--ssl-no-revoke`. A bodyless `POST` needs `-d ''` (the front end requires a Content-Length).

Live service: `https://fieldos-api-567520241418.europe-west3.run.app`.

## 2. Background checks (Cloud Scheduler)

```sh
URL=$(gcloud run services describe fieldos-api --region europe-west3 --format='value(status.url)')
gcloud scheduler jobs create http fieldos-tick --location europe-west3 --schedule="* * * * *" \
  --uri="$URL/internal/tick" --http-method=POST \
  --headers="X-Cron-Secret=$(gcloud secrets versions access latest --secret=fieldos-cron-secret)"
gcloud scheduler jobs run fieldos-tick --location europe-west3   # one manual run; expect HTTP 204 in the logs
```

## 3. Web app on Firebase Hosting

1. In `client/firebase.properties` set `api.baseUrl=<Cloud Run URL>` and keep `firebase.authEmulator=` empty.
2. Build: `./gradlew :webApp:wasmJsBrowserDistribution` (from `client/`).
3. Deploy:

```sh
firebase target:apply hosting app fieldos-saha   # once; maps the "app" target to the default site
firebase deploy --only hosting:app
```

The app is served at `https://fieldos-saha.web.app` (custom domain later: Hosting > Add custom domain,
then add the domain to `FIELDOS_CORS_ORIGINS` and to Firebase Auth > Settings > Authorized domains).

## 4. Firestore rules and indexes

```sh
firebase deploy --only firestore
```

## Updating

Backend: build a new image and run `gcloud run deploy` again with it. Web: build and `firebase deploy --only hosting:app`.
Roll back the API from the Cloud Run console (Revisions > route traffic to an earlier revision).

## Cost notes

- Cloud Run bills while a request is open. SSE streams of signed-in users keep the instance busy, so with
  real daily users expect a few dollars a month above the free tier; set a budget alert (Billing > Budgets).
- Cloud Scheduler: 3 jobs free. Cloud Build: 120 build-minutes per day free. Artifact Registry: 0.5 GB free
  (delete old images now and then).
