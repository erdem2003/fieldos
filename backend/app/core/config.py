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

    @property
    def cors_origin_list(self) -> list[str]:
        return [o.strip() for o in self.cors_origins.split(",") if o.strip()]


@lru_cache
def get_settings() -> Settings:
    return Settings()
