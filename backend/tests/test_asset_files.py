import io

from PIL import Image

from tests.conftest import auth

ASSET = {"name": "Trafo TM-14", "category": "Trafo"}


def _png() -> bytes:
    out = io.BytesIO()
    Image.new("RGB", (40, 30), (200, 10, 10)).save(out, "PNG")
    return out.getvalue()


def test_photos_documents_and_who_may_do_what(client):
    asset = client.post("/v1/assets", json=ASSET, headers=auth("ops-a")).json()
    url = f"/v1/assets/{asset['id']}/files"
    # A technician adds a photo (stored as JPEG); documents are for managers.
    photo = client.post(
        url,
        params={"name": "pano.png"},
        content=_png(),
        headers={**auth("tech-a"), "Content-Type": "image/png"},
    )
    assert photo.status_code == 201, photo.text
    assert photo.json()["kind"] == "photo"
    pdf = b"%PDF-1.4 test"
    assert (
        client.post(
            url, content=pdf, headers={**auth("tech-a"), "Content-Type": "application/pdf"}
        ).status_code
        == 403
    )
    doc = client.post(
        url,
        params={"name": "Bakım talimatı"},
        content=pdf,
        headers={**auth("ops-a"), "Content-Type": "application/pdf"},
    )
    assert doc.status_code == 201 and doc.json()["name"] == "Bakım talimatı.pdf"
    bad = client.post(url, content=b"not a pdf", headers={**auth("ops-a"), "Content-Type": "application/pdf"})
    assert bad.status_code == 422
    files = client.get(url, headers=auth("tech-a")).json()
    assert {f["kind"] for f in files} == {"photo", "pdf"}
    got = client.get(f"{url}/{doc.json()['id']}", headers=auth("tech-a"))
    assert got.content == pdf and got.headers["content-type"] == "application/pdf"
    img = client.get(f"{url}/{photo.json()['id']}", headers=auth("ops-a"))
    assert img.headers["content-type"] == "image/jpeg" and img.content[:2] == b"\xff\xd8"
    # Other companies see nothing; deleting is for managers.
    assert client.get(url, headers=auth("admin-b")).status_code == 404
    assert client.delete(f"{url}/{doc.json()['id']}", headers=auth("tech-a")).status_code == 403
    assert client.delete(f"{url}/{doc.json()['id']}", headers=auth("ops-a")).status_code == 204
    assert len(client.get(url, headers=auth("ops-a")).json()) == 1
