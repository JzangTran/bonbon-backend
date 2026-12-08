from functools import lru_cache

from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    """Read from the environment (INSIGHT_ prefix), e.g. INSIGHT_DATABASE_URL."""

    model_config = SettingsConfigDict(env_prefix="INSIGHT_")

    # The same PostgreSQL as core. Insight reads activity.events and the order tables; it never writes core's tables.
    database_url: str = "postgresql://bonbon:bonbon@localhost:5432/bonbon"
    # Shared secret core sends in X-Internal-Token. Empty only in local development.
    internal_token: str = ""


@lru_cache
def settings() -> Settings:
    return Settings()
