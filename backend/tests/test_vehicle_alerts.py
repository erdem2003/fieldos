from datetime import date

from app.modules.vehicles.service import Vehicle
from tests.conftest import auth


def test_vehicle_dates_alert_once_per_stage(app, client, notif_repo):
    from app.modules.notifications.api import get_service as notifications
    from app.modules.vehicles.api import get_service as vehicles

    vs, ns = vehicles(), notifications()
    vs.repo.save(
        Vehicle(
            "v1", "org-a", "34 FOS 101", inspection_until=date(2026, 10, 19), insurance_until=date(2027, 3, 1)
        )
    )
    vs.repo.save(Vehicle("v2", "org-a", "34 FOS 102", status="inactive", inspection_until=date(2026, 10, 1)))

    def notify(a):
        ns.notify_vehicle_date(
            a.vehicle.organization_id, a.vehicle.team_id, a.vehicle.plate, a.kind, a.stage, a.due
        )

    # 7 days before: the inspection alert (insurance is months away; retired vehicles are skipped).
    assert vs.check_dates(notify, today=date(2026, 10, 12)) == 1
    assert vs.check_dates(notify, today=date(2026, 10, 13)) == 0  # same stage: not repeated
    assert vs.check_dates(notify, today=date(2026, 10, 20)) == 1  # overdue: one more
    items = client.get("/v1/notifications", headers=auth("admin-a")).json()["items"]
    titles = [n["title"] for n in items if n["type"] == "vehicle_due"]
    assert any("34 FOS 101" in t and "muayene" in t for t in titles)
    tech = client.get("/v1/notifications", headers=auth("tech-a")).json()["items"]
    assert all(n["type"] != "vehicle_due" for n in tech)  # technicians are not told
