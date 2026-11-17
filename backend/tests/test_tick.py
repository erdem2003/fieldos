from fastapi.testclient import TestClient

from app.core.config import Settings
from app.main import create_app


def _client(secret: str) -> TestClient:
    return TestClient(create_app(Settings(environment="test", sla_check_seconds=0, cron_secret=secret)))


def test_tick_is_hidden_without_a_configured_secret():
    assert _client("").post("/internal/tick", headers={"X-Cron-Secret": "x"}).status_code == 404


def test_tick_rejects_a_wrong_secret():
    c = _client("s3cret")
    assert c.post("/internal/tick").status_code == 404
    assert c.post("/internal/tick", headers={"X-Cron-Secret": "nope"}).status_code == 404


def test_tick_runs_with_the_right_secret():
    assert _client("s3cret").post("/internal/tick", headers={"X-Cron-Secret": "s3cret"}).status_code == 204
