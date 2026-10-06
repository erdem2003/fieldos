from datetime import UTC, datetime, timedelta

from app.modules.workorders.domain import Location, Priority, WorkOrder, WorkOrderStatus
from tests.conftest import auth

LOCATION = {"address": "Moda Cd. 112", "region": "Kadıköy"}


def _wo(client, priority="HIGH", assignees=(), team=None):
    body = {
        "title": "Trafo arızası",
        "description": "",
        "category": "Trafo",
        "priority": priority,
        "location": LOCATION,
        "assignee_ids": list(assignees),
    }
    if team:
        body["team_id"] = team
    r = client.post("/v1/work-orders", json=body, headers=auth("ops-a"))
    assert r.status_code == 201, r.text
    return r.json()


def _move(client, wo_id, to, who="tech-a", reason=None):
    r = client.post(
        f"/v1/work-orders/{wo_id}/transitions", json={"to": to, "reason": reason}, headers=auth(who)
    )
    assert r.status_code == 200, r.text


def _mine(client, who):
    return client.get("/v1/notifications", headers=auth(who)).json()


def test_assignment_notifies_assignee_and_pushes(client, notif_repo, push):
    notif_repo.add_token("org-a", "u-tech-a", "token-tech-a-xxxxxxxxxxxxxxxx")
    wo = _wo(client, "CRITICAL", ["u-tech-a"])
    mine = _mine(client, "tech-a")
    assert mine["unread"] == 1
    [n] = mine["items"]
    assert (n["type"], n["title"], n["work_order_id"], n["high_priority"]) == (
        "assigned",
        "Yeni kritik görev",
        wo["id"],
        True,
    )
    assert push.sent == [(["token-tech-a-xxxxxxxxxxxxxxxx"], "Yeni kritik görev", True)]
    assert _mine(client, "ops-a")["items"] == []  # the actor is not notified about their own action


def test_critical_unassigned_goes_to_supervisors(client):
    _wo(client, "CRITICAL")
    assert [n["type"] for n in _mine(client, "admin-a")["items"]] == ["critical_unassigned"]
    assert _mine(client, "tech-a")["items"] == []


def test_blocked_review_returned_flow(client):
    wo = _wo(client, assignees=["u-tech-a"])
    _move(client, wo["id"], "ACCEPTED")
    _move(client, wo["id"], "BLOCKED", reason="Bina kapalı")
    blocked = _mine(client, "ops-a")["items"][0]
    assert (blocked["type"], blocked["body"]) == ("blocked", "Bina kapalı")
    _move(client, wo["id"], "IN_PROGRESS")
    _move(client, wo["id"], "PENDING_REVIEW", reason="Sigorta değiştirildi")
    assert _mine(client, "ops-a")["items"][0]["type"] == "pending_review"
    _move(client, wo["id"], "IN_PROGRESS", who="ops-a", reason="Fotoğraf eksik")
    returned = _mine(client, "tech-a")["items"][0]
    assert (returned["type"], returned["body"]) == ("returned", "Fotoğraf eksik")


def test_mark_read_and_prefs(client, notif_repo, push):
    notif_repo.add_token("org-a", "u-tech-a", "token-tech-a-xxxxxxxxxxxxxxxx")
    prefs = client.put("/v1/me/notification-prefs", json={"assigned": False}, headers=auth("tech-a")).json()
    assert prefs["assigned"] is False and prefs["sla"] is True
    _wo(client, assignees=["u-tech-a"])
    assert push.sent == []  # muted for the phone ...
    assert _mine(client, "tech-a")["unread"] == 1  # ... but still in the notification center
    assert (
        client.post("/v1/notifications/read", json={"ids": None}, headers=auth("tech-a")).status_code == 204
    )
    assert _mine(client, "tech-a")["unread"] == 0


def test_devices_and_dead_tokens(client, notif_repo, push):
    token = "fcm-token-" + "x" * 30
    assert client.post("/v1/me/devices", json={"token": token}, headers=auth("tech-a")).status_code == 204
    push.dead.add(token)
    _wo(client, assignees=["u-tech-a"])
    assert notif_repo.tokens["u-tech-a"] == []  # FCM said the token is gone
    assert client.post("/v1/me/devices", json={"token": "short"}, headers=auth("tech-a")).status_code == 422


def test_sla_alerts_once(app, notif_repo):
    from app.modules.notifications.api import get_service

    service = get_service()
    now = datetime.now(UTC)
    wo = WorkOrder(
        "w1",
        "org-a",
        "WO-0099",
        "Kesinti",
        "",
        "Kablo",
        Priority.HIGH,
        WorkOrderStatus.ON_THE_WAY,
        Location("Moda"),
        now + timedelta(minutes=20),
        now,
        "u-ops-a",
        now,
        assignee_ids=["u-tech-a"],
    )
    notif_repo.candidates = [wo]
    assert service.check_sla() == 1
    assert service.check_sla() == 0  # warned once
    wo.sla_due_at = now - timedelta(minutes=1)
    assert service.check_sla() == 1  # missed: one more alert
    kinds = sorted({n.type for n in notif_repo.items})
    assert kinds == ["sla_overdue", "sla_warning"]
    assert {n.uid for n in notif_repo.items} == {"u-admin-a", "u-ops-a", "u-tech-a"}


def test_changes_are_published_to_the_org_stream(client, broker):
    import asyncio

    async def first_event():
        source = broker.subscribe("org-a").__aiter__()
        task = asyncio.ensure_future(source.__anext__())
        await asyncio.sleep(0)
        await asyncio.to_thread(_wo, client)
        event = await asyncio.wait_for(task, 2)
        await source.aclose()
        return event

    event = asyncio.run(first_event())
    assert event["type"] == "work_order"


def test_notifications_follow_the_phone_language(client, notif_repo, push):
    token = "fcm-token-" + "e" * 30
    body = {"token": token, "language": "en"}
    assert client.post("/v1/me/devices", json=body, headers=auth("tech-a")).status_code == 204
    _wo(client, "HIGH", ["u-tech-a"])
    [n] = _mine(client, "tech-a")["items"]
    assert n["title"] == "New job" and " min" in n["body"]  # SLA countdown in English too
    assert push.sent[-1][1] == "New job"
    # Unknown languages fall back to Turkish.
    other = {"token": "fcm-token-" + "f" * 30, "language": "xx"}
    assert client.post("/v1/me/devices", json=other, headers=auth("admin-b")).status_code == 204
    assert "u-admin-b" not in notif_repo.languages
