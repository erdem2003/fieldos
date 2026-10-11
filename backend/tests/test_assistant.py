import json

from app.modules.assistant.api import get_service
from app.modules.assistant.model import ModelError, ModelReply, ToolCall
from tests.conftest import auth
from tests.test_work_orders import create

ASK = {"messages": [{"role": "user", "content": "Kadıköy'de açık iş var mı?"}]}


def _ask(client, body=ASK, who="ops-a"):
    return client.post("/v1/assistant/ask", json=body, headers=auth(who))


def test_answer_uses_read_only_tools_and_links_work_orders(client, ai_model):
    wo = create(client)
    ai_model.replies = [
        ModelReply(None, [ToolCall("c1", "work_orders", {"scope": "open", "region": "kadıköy"})]),
        ModelReply(f"Evet, 1 açık iş var: {wo['number']}."),
    ]
    r = _ask(client)
    assert r.status_code == 200, r.text
    body = r.json()
    assert body["answer"].endswith(f"{wo['number']}.")
    assert [w["id"] for w in body["work_orders"]] == [wo["id"]]
    assert body["sources"] == ["work_orders"] and (body["used"], body["limit"]) == (1, 3)
    # The model saw the tool result for this organization only.
    tool_msg = ai_model.requests[1][-1]
    assert tool_msg["role"] == "tool" and json.loads(tool_msg["content"])["count"] == 1


def test_other_tools_and_unknown_tool(client, ai_model):
    ai_model.replies = [
        ModelReply(
            None,
            [
                ToolCall("a", "teams", {}),
                ToolCall("b", "vehicles", {"filter": "due"}),
                ToolCall("c", "drop_db", {}),
            ],
        ),
        ModelReply("Bilgi yok."),
    ]
    r = _ask(client)
    assert r.status_code == 200, r.text
    results = [json.loads(m["content"]) for m in ai_model.requests[1] if m["role"] == "tool"]
    assert "items" in results[0] and results[1]["count"] == 0 and "error" in results[2]


def test_daily_limit_and_roles(client, ai_model):
    for _ in range(3):
        ai_model.replies.append(ModelReply("Tamam."))
        assert _ask(client).status_code == 200
    assert _ask(client).status_code == 429
    assert client.get("/v1/assistant/status", headers=auth("ops-a")).json() == {
        "configured": True,
        "used": 3,
        "limit": 3,
    }
    assert _ask(client, who="tech-a").status_code == 403


def test_bad_requests_and_provider_errors(client, ai_model):
    only_assistant = {"messages": [{"role": "assistant", "content": "Merhaba"}]}
    assert _ask(client, only_assistant).status_code == 422

    class Failing:
        def complete(self, messages, tools):
            raise ModelError("AI provider error 401: bad key")

    service = get_service()  # the app's service; swap its model
    service.model = Failing()
    assert _ask(client).status_code == 502
    service.model = None
    assert _ask(client).status_code == 503
    assert client.get("/v1/assistant/status", headers=auth("ops-a")).json()["configured"] is False
    # Failed questions are not counted.
    assert client.get("/v1/assistant/status", headers=auth("ops-a")).json()["used"] == 0


def test_work_order_summary_is_counted_once_and_cached(client, ai_model):
    wo = create(client)
    ai_model.replies = [ModelReply("Trafo bölgesinde kesinti; önce termal ölçüm, sonra yağ seviyesi.")]
    url = f"/v1/assistant/work-orders/{wo['id']}/summary"
    r = client.post(url, headers=auth("ops-a"))
    assert r.status_code == 200, r.text
    assert r.json()["summary"].startswith("Trafo") and r.json()["used"] == 1
    # The model got the job as data, without tools.
    sent = ai_model.requests[0]
    assert sent[0]["role"] == "system" and wo["number"] in sent[1]["content"]
    # Same version: served from the cache, no new question counted.
    again = client.post(url, headers=auth("ops-a"))
    assert again.json()["used"] == 1 and len(ai_model.requests) == 1
    assert client.post(url, headers=auth("tech-a")).status_code == 403
    assert client.post(url, headers=auth("admin-b")).status_code == 404
    assert client.post("/v1/assistant/work-orders/nope/summary", headers=auth("ops-a")).status_code == 404
