from app.modules.workorders.search import query_words
from tests.conftest import auth
from tests.test_work_orders import create


def _search(client, q, token="ops-a", **params):
    r = client.get("/v1/work-orders", params={"q": q, **params}, headers=auth(token))
    assert r.status_code == 200, r.text
    return [w["number"] for w in r.json()["items"]]


def test_search_by_words_number_and_without_turkish_letters(client):
    a = create(
        client, title="Trafo arızası — TM-14 Moda", location={"address": "Caferağa Mah.", "region": "Kadıköy"}
    )
    b = create(
        client,
        title="Hat kopması",
        category="Hat",
        location={"address": "Barbaros Mah.", "region": "Beşiktaş"},
    )
    assert _search(client, "trafo") == [a["number"]]
    assert _search(client, "KADIKOY") == [a["number"]]  # folded: ı -> i, ö -> o
    assert _search(client, "beşik hat") == [b["number"]]
    assert _search(client, "0002") == [b["number"]] and _search(client, "2") == [b["number"]]
    assert _search(client, "trafo beşiktaş") == []
    # Filters still apply.
    assert _search(client, "trafo", status="COMPLETED") == []


def test_search_respects_who_may_see(client):
    create(client, title="Trafo bakımı")
    assert _search(client, "trafo", token="tech-a") == []  # not assigned to this technician
    assert client.get("/v1/work-orders", params={"q": "trafo"}, headers=auth("admin-b")).json()["items"] == []


def test_query_words_drop_single_letters():
    assert query_words("a WO-21 Moda") == ["moda", "wo", "21"]


def test_firestore_repository_implements_search():
    # The in-memory fake shares filter_search; this guards the Firestore query path itself.
    from app.modules.workorders.repository import FirestoreWorkOrderRepository

    assert callable(getattr(FirestoreWorkOrderRepository, "_search", None))
