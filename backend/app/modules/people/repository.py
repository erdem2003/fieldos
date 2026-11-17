"""Storage for employee cards, their documents and password set-up links (layout in service.py)."""

from __future__ import annotations

import copy
from datetime import date, datetime
from typing import Protocol

from app.modules.people.model import EmployeeDocument, PasswordSetup, Profile


class PeopleRepository(Protocol):
    def profile(self, org_id: str, uid: str) -> Profile: ...
    def save_profile(self, org_id: str, profile: Profile, by: str, at: datetime) -> None: ...
    def set_member_phone(self, org_id: str, uid: str, phone: str | None) -> None: ...
    def documents(self, org_id: str, uid: str) -> list[EmployeeDocument]: ...
    def document(self, org_id: str, doc_id: str) -> EmployeeDocument | None: ...
    def save_document(self, doc: EmployeeDocument) -> None: ...
    def delete_document(self, org_id: str, doc_id: str) -> None: ...
    def all_documents(self) -> list[EmployeeDocument]: ...
    def mark_document_alert(self, org_id: str, doc_id: str, marker: str) -> None: ...
    def save_setup(self, setup: PasswordSetup) -> None: ...
    def setup(self, token_hash: str) -> PasswordSetup | None: ...
    def revoke_setups(self, uid: str, at: datetime) -> None: ...
    def use_setup(self, token_hash: str, at: datetime) -> bool: ...


def _iso(d: date | None) -> str | None:
    return d.isoformat() if d else None


def _day(v: str | None) -> date | None:
    try:
        return date.fromisoformat(v) if v else None
    except ValueError:
        return None


class FirestorePeopleRepository:
    def __init__(self, client) -> None:
        self.db = client

    def _org(self, org_id: str):
        return self.db.collection("organizations").document(org_id)

    def profile(self, org_id: str, uid: str) -> Profile:
        snap = self._org(org_id).collection("profiles").document(uid).get()
        d = snap.to_dict() if snap.exists else {}
        work, contact, emergency, sensitive = (
            d.get(k) or {} for k in ("work", "contact", "emergency", "sensitive")
        )
        return Profile(
            uid=uid,
            position=work.get("position"),
            department=work.get("department"),
            employee_no=work.get("employeeNo"),
            start_date=_day(work.get("startDate")),
            employment_type=work.get("employmentType"),
            manager_uid=work.get("managerUid"),
            mobile=contact.get("mobile"),
            personal_email=contact.get("personalEmail"),
            address=contact.get("address"),
            emergency_name=emergency.get("name"),
            emergency_relation=emergency.get("relation"),
            emergency_phone=emergency.get("phone"),
            national_id_enc=sensitive.get("nationalIdEnc"),
            national_id_last3=sensitive.get("nationalIdLast3"),
            birth_date=_day(sensitive.get("birthDate")),
            license_class=sensitive.get("licenseClass"),
        )

    def save_profile(self, org_id: str, p: Profile, by: str, at: datetime) -> None:
        self._org(org_id).collection("profiles").document(p.uid).set(
            {
                "work": {
                    "position": p.position,
                    "department": p.department,
                    "employeeNo": p.employee_no,
                    "startDate": _iso(p.start_date),
                    "employmentType": p.employment_type,
                    "managerUid": p.manager_uid,
                },
                "contact": {"mobile": p.mobile, "personalEmail": p.personal_email, "address": p.address},
                "emergency": {
                    "name": p.emergency_name,
                    "relation": p.emergency_relation,
                    "phone": p.emergency_phone,
                },
                "sensitive": {
                    "nationalIdEnc": p.national_id_enc,
                    "nationalIdLast3": p.national_id_last3,
                    "birthDate": _iso(p.birth_date),
                    "licenseClass": p.license_class,
                },
                "updatedAt": at,
                "updatedBy": by,
            }
        )

    def set_member_phone(self, org_id: str, uid: str, phone: str | None) -> None:
        ref = self._org(org_id).collection("members").document(uid)
        if ref.get().exists:
            ref.update({"phone": phone})

    def _doc(self, org_id: str, doc_id: str, d: dict) -> EmployeeDocument:
        return EmployeeDocument(
            id=doc_id,
            organization_id=org_id,
            uid=d["uid"],
            title=d["title"],
            expires_on=_day(d.get("expiresOn")),
            content_type=d.get("contentType", "application/octet-stream"),
            size=int(d.get("size", 0)),
            uploaded_at=d["uploadedAt"],
            uploaded_by=d.get("uploadedBy", ""),
            alert=d.get("alert", ""),
        )

    def documents(self, org_id: str, uid: str) -> list[EmployeeDocument]:
        from google.cloud.firestore_v1.base_query import FieldFilter

        q = self._org(org_id).collection("profileDocuments").where(filter=FieldFilter("uid", "==", uid))
        return [self._doc(org_id, s.id, s.to_dict()) for s in q.stream()]

    def document(self, org_id: str, doc_id: str) -> EmployeeDocument | None:
        snap = self._org(org_id).collection("profileDocuments").document(doc_id).get()
        return self._doc(org_id, snap.id, snap.to_dict()) if snap.exists else None

    def save_document(self, doc: EmployeeDocument) -> None:
        self._org(doc.organization_id).collection("profileDocuments").document(doc.id).set(
            {
                "uid": doc.uid,
                "title": doc.title,
                "expiresOn": _iso(doc.expires_on),
                "contentType": doc.content_type,
                "size": doc.size,
                "uploadedAt": doc.uploaded_at,
                "uploadedBy": doc.uploaded_by,
                "alert": doc.alert,
            }
        )

    def delete_document(self, org_id: str, doc_id: str) -> None:
        self._org(org_id).collection("profileDocuments").document(doc_id).delete()

    def all_documents(self) -> list[EmployeeDocument]:
        out = []
        for s in self.db.collection_group("profileDocuments").stream():
            d = s.to_dict()
            if d.get("expiresOn"):
                out.append(self._doc(s.reference.parent.parent.id, s.id, d))
        return out

    def mark_document_alert(self, org_id: str, doc_id: str, marker: str) -> None:
        self._org(org_id).collection("profileDocuments").document(doc_id).update({"alert": marker})

    def save_setup(self, s: PasswordSetup) -> None:
        self.db.collection("passwordSetups").document(s.token_hash).set(
            {
                "uid": s.uid,
                "organizationId": s.organization_id,
                "email": s.email,
                "displayName": s.display_name,
                "createdBy": s.created_by,
                "createdAt": s.created_at,
                "expiresAt": s.expires_at,
                "usedAt": None,
                "revokedAt": None,
            }
        )

    def setup(self, token_hash: str) -> PasswordSetup | None:
        snap = self.db.collection("passwordSetups").document(token_hash).get()
        if not snap.exists:
            return None
        d = snap.to_dict()
        return PasswordSetup(
            token_hash=token_hash,
            uid=d["uid"],
            organization_id=d["organizationId"],
            email=d["email"],
            display_name=d.get("displayName", ""),
            created_by=d.get("createdBy", ""),
            created_at=d["createdAt"],
            expires_at=d["expiresAt"],
            used_at=d.get("usedAt"),
            revoked_at=d.get("revokedAt"),
        )

    def revoke_setups(self, uid: str, at: datetime) -> None:
        from google.cloud.firestore_v1.base_query import FieldFilter

        q = self.db.collection("passwordSetups").where(filter=FieldFilter("uid", "==", uid))
        for s in q.stream():
            d = s.to_dict()
            if d.get("usedAt") is None and d.get("revokedAt") is None:
                s.reference.update({"revokedAt": at})

    def use_setup(self, token_hash: str, at: datetime) -> bool:
        """Marks the link used inside a transaction: two submits of one link cannot both win."""
        from google.cloud import firestore

        ref = self.db.collection("passwordSetups").document(token_hash)

        @firestore.transactional
        def run(tx) -> bool:
            snap = ref.get(transaction=tx)
            if not snap.exists:
                return False
            d = snap.to_dict()
            if d.get("usedAt") is not None or d.get("revokedAt") is not None or d["expiresAt"] <= at:
                return False
            tx.update(ref, {"usedAt": at})
            return True

        return run(self.db.transaction())


class InMemoryPeopleRepository:
    def __init__(self) -> None:
        self.profiles: dict[tuple[str, str], Profile] = {}
        self.phones: dict[tuple[str, str], str | None] = {}
        self.docs: dict[tuple[str, str], EmployeeDocument] = {}
        self.setups: dict[str, PasswordSetup] = {}

    def profile(self, org_id, uid):
        return copy.deepcopy(self.profiles.get((org_id, uid))) or Profile(uid=uid)

    def save_profile(self, org_id, profile, by, at):
        self.profiles[(org_id, profile.uid)] = copy.deepcopy(profile)

    def set_member_phone(self, org_id, uid, phone):
        self.phones[(org_id, uid)] = phone

    def documents(self, org_id, uid):
        return [copy.deepcopy(d) for (o, _), d in self.docs.items() if o == org_id and d.uid == uid]

    def document(self, org_id, doc_id):
        return copy.deepcopy(self.docs.get((org_id, doc_id)))

    def save_document(self, doc):
        self.docs[(doc.organization_id, doc.id)] = copy.deepcopy(doc)

    def delete_document(self, org_id, doc_id):
        self.docs.pop((org_id, doc_id), None)

    def all_documents(self):
        return [copy.deepcopy(d) for d in self.docs.values() if d.expires_on]

    def mark_document_alert(self, org_id, doc_id, marker):
        self.docs[(org_id, doc_id)].alert = marker

    def save_setup(self, setup):
        self.setups[setup.token_hash] = copy.deepcopy(setup)

    def setup(self, token_hash):
        return copy.deepcopy(self.setups.get(token_hash))

    def revoke_setups(self, uid, at):
        for s in self.setups.values():
            if s.uid == uid and s.used_at is None and s.revoked_at is None:
                s.revoked_at = at

    def use_setup(self, token_hash, at):
        s = self.setups.get(token_hash)
        if s is None or s.used_at or s.revoked_at or s.expires_at <= at:
            return False
        s.used_at = at
        return True
