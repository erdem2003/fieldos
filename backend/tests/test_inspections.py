import io

import pytest
from PIL import Image

from tests.conftest import auth
from tests.test_work_orders import create

TEMPLATES = {
    "templates": [
        {"category": "Trafo", "items": ["KKD kontrolü", "Topraklama yapıldı"], "min_photos": 1},
        {"category": "Genel", "items": ["Alan temizlendi"], "min_photos": 0},
    ]
}


def _jpeg(w=2000, h=1500):
    b = io.BytesIO()
    Image.new("RGB", (w, h), (30, 60, 90)).save(b, "JPEG")
    return b.getvalue()


def _move(client, wo_id, *steps, who="tech-a"):
    for to in steps:
        r = client.post(f"/v1/work-orders/{wo_id}/transitions", json={"to": to}, headers=auth(who))
        assert r.status_code == 200, r.text


@pytest.fixture
def job(client):
    assert client.put("/v1/checklist-templates", json=TEMPLATES, headers=auth("ops-a")).status_code == 200
    wo = create(client, assignee_ids=["u-tech-a"])  # category "Trafo"
    _move(client, wo["id"], "ACCEPTED", "ON_THE_WAY", "IN_PROGRESS")
    return wo["id"]


def _photo(client, wo_id, who="tech-a"):
    return client.post(
        f"/v1/work-orders/{wo_id}/photos",
        content=_jpeg(),
        headers={**auth(who), "Content-Type": "image/jpeg"},
    )


def test_complete_with_checklist_and_photo(client, job):
    checklist = client.get(f"/v1/work-orders/{job}/checklist", headers=auth("tech-a")).json()
    assert checklist["template"]["category"] == "Trafo" and checklist["report"] is None
    r = _photo(client, job)
    assert r.status_code == 200, r.text
    [photo_id] = r.json()["photo_ids"]
    image = client.get(f"/v1/work-orders/{job}/photos/{photo_id}", headers=auth("ops-a"))
    assert image.status_code == 200 and max(Image.open(io.BytesIO(image.content)).size) == 1280
    body = {"checked": ["KKD kontrolü", "Topraklama yapıldı"], "note": "Bağlantı ucu değiştirildi"}
    done = client.post(f"/v1/work-orders/{job}/complete", json=body, headers=auth("tech-a"))
    assert done.status_code == 200 and done.json()["status"] == "PENDING_REVIEW"
    report = client.get(f"/v1/work-orders/{job}/checklist", headers=auth("ops-a")).json()["report"]
    assert [i["done"] for i in report["items"]] == [True, True]
    assert report["note"] == "Bağlantı ucu değiştirildi" and report["submitted_by"] == "u-tech-a"


def test_template_rules_are_enforced(client, job):
    body = {"checked": ["KKD kontrolü"], "note": "Bitti"}
    r = client.post(f"/v1/work-orders/{job}/complete", json=body, headers=auth("tech-a"))
    assert r.status_code == 422  # an item is not ticked
    body["checked"].append("Topraklama yapıldı")
    r = client.post(f"/v1/work-orders/{job}/complete", json=body, headers=auth("tech-a"))
    assert r.status_code == 422  # the photo is missing
    assert _photo(client, job, who="tech-a2").status_code == 404  # not assigned: cannot see the job


def test_fallback_template_and_limits(client):
    assert client.put("/v1/checklist-templates", json=TEMPLATES, headers=auth("ops-a")).status_code == 200
    wo = create(client, category="Aydınlatma", assignee_ids=["u-tech-a"])
    tpl = client.get(f"/v1/work-orders/{wo['id']}/checklist", headers=auth("tech-a")).json()["template"]
    assert tpl["category"] == "Genel"
    assert _photo(client, wo["id"]).status_code == 409  # not in progress yet
    assert client.put("/v1/checklist-templates", json=TEMPLATES, headers=auth("tech-a")).status_code == 403
    dup = {"templates": [TEMPLATES["templates"][0], TEMPLATES["templates"][0]]}
    assert client.put("/v1/checklist-templates", json=dup, headers=auth("ops-a")).status_code == 422


def test_defaults_without_saved_templates(client):
    tpls = client.get("/v1/checklist-templates", headers=auth("tech-a")).json()["templates"]
    assert [t["category"] for t in tpls] == ["Genel"]
