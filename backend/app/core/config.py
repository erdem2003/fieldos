from functools import lru_cache

from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    """Runtime configuration. Values come from the environment (prefix FIELDOS_) or a local .env file."""

    model_config = SettingsConfigDict(env_prefix="FIELDOS_", env_file=".env", extra="ignore")

    environment: str = "development"
    firebase_project_id: str = "fieldos-saha"
    # Comma-separated list of allowed browser origins for CORS.
    cors_origins: str = "http://localhost:8080,http://127.0.0.1:8090"
    log_level: str = "INFO"
    # Real-time fan-out across instances (e.g. Upstash). Empty: in-process broker (single instance).
    redis_url: str = ""
    # Periodic SLA alert check; 0 disables (tests). Production may use Cloud Scheduler instead.
    sla_check_seconds: int = 60
    # Shared secret Cloud Scheduler sends as X-Cron-Secret to POST /internal/tick (SLA, reports, vehicle
    # dates). Empty: the endpoint answers 404. Use it with sla_check_seconds=0 on Cloud Run.
    cron_secret: str = ""
    # AI assistant (OpenAI). Empty key: the assistant page says it is not configured.
    openai_api_key: str = ""
    openai_model: str = "gpt-4.1-mini"
    # Any OpenAI-compatible Chat Completions endpoint (also a local stub for UI tests).
    openai_base_url: str = "https://api.openai.com/v1"
    # Questions per organization per day: platform-wide cost cap; the plan's own limit applies below it.
    ai_daily_limit: int = 200
    # Subscriptions: Stripe TEST mode only (sk_test_...). Empty: the billing page says it is not set up.
    stripe_secret_key: str = ""
    # Signing secret of the webhook endpoint (whsec_...), e.g. from `stripe listen`.
    stripe_webhook_secret: str = ""
    # Outgoing e-mail (scheduled reports) over SMTP; empty host = no e-mail. Port 465 = SSL, else STARTTLS.
    smtp_host: str = ""
    smtp_port: int = 587
    smtp_user: str = ""
    smtp_password: str = ""
    smtp_from: str = "FieldOS <rapor@fieldos.app>"
    # Fernet key (base64, 32 bytes) for identity numbers on employee cards; empty: they cannot be saved.
    pii_key: str = ""
    # Where demo requests from the marketing site are e-mailed (needs SMTP); empty: stored only.
    leads_email: str = ""
    # Where Stripe sends the browser back after Checkout / the billing portal.
    app_url: str = "http://127.0.0.1:8090"

    @property
    def cors_origin_list(self) -> list[str]:
        return [o.strip() for o in self.cors_origins.split(",") if o.strip()]


@lru_cache
def get_settings() -> Settings:
    return Settings()
