import pytest
from fastapi.testclient import TestClient

from app.core.config import Settings
from app.main import create_app
from app.modules.organizations.service import OrganizationService
from tests.fakes import FakeClaims, InMemoryOrganizationRepository

# token -> decoded claims, as firebase-admin would return them
TOKENS = {
    "tech-a": {
        "uid": "u-tech-a",
        "email": "elif@bogazici-elektrik.com.tr",
        "org": "org-a",
        "role": "field_technician",
    },
    "admin-a": {
        "uid": "u-admin-a",
        "email": "admin@bogazici-elektrik.com.tr",
        "org": "org-a",
        "role": "company_admin",
    },
    "admin-b": {
        "uid": "u-admin-b",
        "email": "admin@anadolu-enerji.com.tr",
        "org": "org-b",
        "role": "company_admin",
    },
    "no-org": {"uid": "u-new", "email": "new@yeni-sirket.com.tr"},
    "invitee": {"uid": "u-invitee", "email": "elif.demir@bogazici-elektrik.com.tr"},
    "forged-role": {"uid": "u-x", "email": "x@yeni-sirket.com.tr", "org": "org-a", "role": "god_mode"},
}


class FakeVerifier:
    def verify(self, id_token: str) -> dict:
        if id_token not in TOKENS:
            raise ValueError("invalid token")
        return TOKENS[id_token]


@pytest.fixture
def repo():
    return InMemoryOrganizationRepository()


@pytest.fixture
def claims():
    return FakeClaims()


@pytest.fixture
def app(repo, claims):
    return create_app(
        Settings(environment="test"),
        verifier=FakeVerifier(),
        organization_service=OrganizationService(repo, claims),
    )


@pytest.fixture
def client(app):
    return TestClient(app)


def auth(token: str) -> dict:
    return {"Authorization": f"Bearer {token}"}
