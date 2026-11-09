from datetime import UTC, datetime

from tests.conftest import auth
from tests.test_work_orders import create


def test_schedule_settings_and_sample_mail(client, mailer):
    assert client.get("/v1/report-schedule", headers=auth("tech-a")).status_code == 403
    bad = client.put(
        "/v1/report-schedule", json={"weekly": True, "recipients": ["not-an-email"]}, headers=auth("ops-a")
    )
    assert bad.status_code == 422
    body = {
        "weekly": True,
        "recipients": ["Selin@Bogazici.com.tr", "ops@bogazici.com.tr"],
        "sections": ["summary", "csv", "x"],
    }
    r = client.put("/v1/report-schedule", json=body, headers=auth("ops-a"))
    assert r.status_code == 200, r.text
    assert r.json()["recipients"][0] == "selin@bogazici.com.tr" and r.json()["sections"] == ["summary", "csv"]
    create(client)
    sample = client.post("/v1/report-schedule/sample", headers=auth("admin-a"))
    assert sample.status_code == 200 and sample.json()["last_sent_count"] == 2
    mail = mailer.sent[-1]
    assert mail.subject.startswith("[Örnek] Boğaziçi") and "Açılan iş" in mail.text
    assert mail.attachments[0].name.endswith(".csv") and mail.attachments[0].data.startswith("﻿".encode())


def test_weekly_report_goes_out_once_on_monday_morning(app, client, mailer):
    from app.modules.reports.api import get_schedule

    client.put("/v1/report-schedule", json={"weekly": True, "recipients": ["a@b.co"]}, headers=auth("ops-a"))
    svc = get_schedule()
    svc.now = lambda: datetime(2026, 11, 9, 4, 0, tzinfo=UTC)  # Monday 07:00 in Istanbul: too early
    assert svc.tick() == 0
    svc.now = lambda: datetime(2026, 11, 9, 6, 0, tzinfo=UTC)  # 09:00
    assert svc.tick() == 1 and svc.tick() == 0  # once per week
    svc.now = lambda: datetime(2026, 11, 10, 6, 0, tzinfo=UTC)  # Tuesday
    assert svc.tick() == 0
