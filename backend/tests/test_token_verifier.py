from types import SimpleNamespace

import pytest
from firebase_admin import auth

from app.core.security import FirebaseTokenVerifier


@pytest.fixture
def verifier(monkeypatch):
    calls = {"get_user": 0}
    users = {"u1": SimpleNamespace(tokens_valid_after_timestamp=1_000_000, disabled=False)}

    def get_user(uid):
        calls["get_user"] += 1
        return users[uid]

    monkeypatch.setattr(
        auth, "verify_id_token", lambda token, check_revoked: {"uid": "u1", "iat": int(token)}
    )
    monkeypatch.setattr(auth, "get_user", get_user)
    monkeypatch.setattr("app.core.firebase.ensure_firebase_app", lambda project_id: None)
    v = FirebaseTokenVerifier("p", revocation_ttl_seconds=300)
    return v, calls, users


def test_revocation_lookup_is_cached_per_user(verifier):
    v, calls, _ = verifier
    for _ in range(5):
        assert v.verify("2000")["uid"] == "u1"
    assert calls["get_user"] == 1  # one network lookup for a burst of requests


def test_revoked_and_disabled_are_rejected(verifier):
    v, _, users = verifier
    with pytest.raises(auth.RevokedIdTokenError):
        v.verify("999")  # issued before tokens_valid_after (1000 s)
    users["u1"].disabled = True
    v._users.clear()
    with pytest.raises(auth.UserDisabledError):
        v.verify("2000")


def test_unreachable_firebase_does_not_block_requests(verifier, monkeypatch):
    v, _, _ = verifier

    def down(uid):
        raise ConnectionError("network down")

    monkeypatch.setattr(auth, "get_user", down)
    assert v.verify("2000")["uid"] == "u1"  # signature verified, revocation check skipped
