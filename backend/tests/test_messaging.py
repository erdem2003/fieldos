from tests.conftest import auth

LOCATION = {"address": "Moda Cd. 112", "region": "Kadıköy"}


def _team(client, name, members):
    body = {"name": name, "region": "Kadıköy", "skills": [], "leader_uid": None, "member_uids": members}
    r = client.post("/v1/teams", json=body, headers=auth("ops-a"))
    assert r.status_code == 201, r.text
    return r.json()


def _wo(client, team=None, assignees=()):
    body = {
        "title": "Trafo arızası",
        "description": "",
        "category": "Trafo",
        "priority": "HIGH",
        "location": LOCATION,
        "assignee_ids": list(assignees),
    }
    if team:
        body["team_id"] = team
    r = client.post("/v1/work-orders", json=body, headers=auth("ops-a"))
    assert r.status_code == 201, r.text
    return r.json()


def _post(client, conv, text, who):
    return client.post(f"/v1/conversations/{conv}/messages", json={"text": text}, headers=auth(who))


def _convs(client, who):
    r = client.get("/v1/conversations", headers=auth(who))
    assert r.status_code == 200, r.text
    return {c["id"]: c for c in r.json()}


def test_team_chat_unread_receipts_and_push(client, notif_repo, push):
    team = _team(client, "Kadıköy-2", ["u-tech-a", "u-tech-a2"])
    conv = f"team-{team['id']}"
    notif_repo.add_token("org-a", "u-tech-a", "token-tech-a-xxxxxxxxxxxxxxxx")
    notif_repo.set_prefs("org-a", "u-tech-a2", {"messages": False})
    notif_repo.add_token("org-a", "u-tech-a2", "token-tech-a2-xxxxxxxxxxxxxxx")

    assert _convs(client, "tech-a")[conv]["unread"] == 0  # team chats are listed even when empty
    r = _post(client, conv, "Varınca önce termal ölçüm.", "ops-a")
    assert r.status_code == 201, r.text
    assert r.json()["seq"] == 1 and r.json()["sender_uid"] == "u-ops-a"
    # Push to team members who allow message pushes; never to the sender.
    assert [p[0] for p in push.sent] == [["token-tech-a-xxxxxxxxxxxxxxxx"]]

    mine = _convs(client, "tech-a")[conv]
    assert (mine["unread"], mine["last_text"], mine["title"]) == (
        1,
        "Varınca önce termal ölçüm.",
        "Kadıköy-2",
    )
    assert sorted(mine["participants"]) == ["u-tech-a", "u-tech-a2"]
    assert client.post(f"/v1/conversations/{conv}/read", headers=auth("tech-a")).status_code == 204
    assert _convs(client, "tech-a")[conv]["unread"] == 0

    thread = client.get(f"/v1/conversations/{conv}/messages", headers=auth("ops-a")).json()
    assert [m["text"] for m in thread["messages"]] == ["Varınca önce termal ölçüm."]
    reads = {r["uid"]: r["seq"] for r in thread["reads"]}
    assert reads == {"u-ops-a": 1, "u-tech-a": 1}  # “1 kişi okudu” under the operator's message
    assert thread["names"]["u-tech-a"] == "Elif Demir"


def test_access_follows_team_and_assignment(client):
    team = _team(client, "Kadıköy-2", ["u-tech-a"])
    other = _team(client, "Üsküdar-3", ["u-tech-a2"])
    assert _post(client, f"team-{other['id']}", "Merhaba", "tech-a").status_code == 404
    assert (
        client.get(f"/v1/conversations/team-{other['id']}/messages", headers=auth("tech-a")).status_code
        == 404
    )
    assert _post(client, "team-nope", "Merhaba", "ops-a").status_code == 404
    assert client.get("/v1/conversations", headers=auth("customer-a")).status_code == 403
    assert client.get("/v1/conversations", headers=auth("admin-b")).json() == []  # other organization
    assert _post(client, f"team-{team['id']}", "  ", "tech-a").status_code == 422

    wo = _wo(client, assignees=["u-tech-a2"])
    assert f"wo-{wo['id']}" in _convs(client, "tech-a2")
    assert f"wo-{wo['id']}" not in _convs(client, "tech-a")
    assert _post(client, f"wo-{wo['id']}", "Yoldayım", "tech-a2").status_code == 201
    assert _post(client, f"wo-{wo['id']}", "Ben de geleyim mi?", "tech-a").status_code == 404
    assert f"wo-{wo['id']}" in _convs(client, "admin-a")  # admins see every active conversation


def test_work_order_changes_become_system_lines(client):
    team = _team(client, "Kadıköy-2", ["u-tech-a"])
    wo = _wo(client, team=team["id"], assignees=["u-tech-a"])
    r = client.post(
        f"/v1/work-orders/{wo['id']}/transitions", json={"to": "ACCEPTED"}, headers=auth("tech-a")
    )
    assert r.status_code == 200, r.text

    job = client.get(f"/v1/conversations/wo-{wo['id']}/messages", headers=auth("tech-a")).json()
    events = [m["event"] for m in job["messages"]]
    assert [e["type"] for e in events] == ["created", "status"]
    assert events[1]["status"] == "ACCEPTED" and all(m["sender_uid"] is None for m in job["messages"])
    team_chat = client.get(f"/v1/conversations/team-{team['id']}/messages", headers=auth("tech-a")).json()
    assert [m["event"]["type"] for m in team_chat["messages"]] == ["status"]
    # System lines show up in the timeline but do not count as unread.
    assert _convs(client, "tech-a")[f"wo-{wo['id']}"]["unread"] == 0


def test_resent_message_with_same_client_id_is_stored_once(client, notif_repo, push):
    team = _team(client, "Kadıköy-2", ["u-tech-a", "u-tech-a2"])
    conv = f"team-{team['id']}"
    notif_repo.add_token("org-a", "u-tech-a2", "token-tech-a2-xxxxxxxxxxxxxxx")
    body = {"text": "Yoldayım", "client_id": "m-7f3a"}
    first = client.post(f"/v1/conversations/{conv}/messages", json=body, headers=auth("tech-a"))
    again = client.post(f"/v1/conversations/{conv}/messages", json=body, headers=auth("tech-a"))
    assert first.status_code == again.status_code == 201
    assert first.json()["seq"] == again.json()["seq"] == 1
    thread = client.get(f"/v1/conversations/{conv}/messages", headers=auth("tech-a")).json()
    assert [m["text"] for m in thread["messages"]] == ["Yoldayım"]
    assert len(push.sent) == 1  # no second push for the repeat
    other = client.post(
        f"/v1/conversations/{conv}/messages",
        json={"text": "Vardım", "client_id": "m-8b1c"},
        headers=auth("tech-a"),
    )
    assert other.json()["seq"] == 2


def test_photo_message_with_caption(client):
    import io

    from PIL import Image

    team = _team(client, "Kadıköy-2", ["u-tech-a"])
    conv = f"team-{team['id']}"
    out = io.BytesIO()
    Image.new("RGB", (60, 40), (10, 120, 200)).save(out, "PNG")
    r = client.post(
        f"/v1/conversations/{conv}/photos",
        params={"caption": "Pano kapağı açık"},
        content=out.getvalue(),
        headers={**auth("tech-a"), "Content-Type": "image/png"},
    )
    assert r.status_code == 201, r.text
    msg = r.json()
    assert msg["photo_id"] and msg["text"] == "Pano kapağı açık"
    photo = client.get(f"/v1/conversations/{conv}/photos/{msg['photo_id']}", headers=auth("ops-a"))
    assert photo.status_code == 200 and photo.content[:2] == b"\xff\xd8"
    # Only people of the conversation; text-only body rules still hold.
    assert client.get(
        f"/v1/conversations/{conv}/photos/{msg['photo_id']}", headers=auth("tech-a2")
    ).status_code in (403, 404)
    assert (
        client.post(
            f"/v1/conversations/{conv}/photos",
            content=b"x",
            headers={**auth("tech-a"), "Content-Type": "text/plain"},
        ).status_code
        == 415
    )
    thread = client.get(f"/v1/conversations/{conv}/messages", headers=auth("ops-a")).json()
    assert thread["messages"][-1]["photo_id"] == msg["photo_id"]
