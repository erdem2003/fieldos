"""Employee card, documents, direct accounts and password set-up links (Figma: Çalışan kartı ve hesaplar).

Who sees what on a card:
    work fields          anyone whose employees.view scope covers the person, and the person
    contact, emergency   employees.contact scope, and the person (who may also edit them)
    national id, birth   employees.sensitive only; the id is encrypted at rest and shown masked.
                         Revealing it, and opening someone's document, is written to the change log.
    documents            employees.sensitive, and the person (read only)

Direct accounts: an admin creates the Firebase account without a password and gets a one-time link
(72 hours) the person uses to choose their own password. Nobody but the person ever knows it.

Firestore layout:
    organizations/{orgId}/profiles/{uid}            work, contact, emergency, sensitive, updated*
    organizations/{orgId}/profileDocuments/{id}     uid, title, expiresOn, contentType, size, uploaded*
                                                    (bytes in the blob store under doc-{id})
    passwordSetups/{sha256(token)}                  uid, organizationId, email, expiresAt, usedAt, revokedAt
"""

from __future__ import annotations

import hashlib
import re
import secrets
import uuid
from collections.abc import Callable
from dataclasses import dataclass, field
from datetime import UTC, date, datetime, timedelta
from typing import Protocol

from app.core.permissions import ALL, CUSTOMER_APP, TEAM
from app.core.security import Principal
from app.modules.people.model import EmployeeDocument, PasswordSetup, Profile
from app.modules.people.repository import PeopleRepository

SETUP_TTL = timedelta(hours=72)
MAX_DOCUMENT = 5 * 1024 * 1024
MAX_DOCUMENTS = 30
DOCUMENT_TYPES = ("application/pdf", "image/jpeg", "image/png", "image/webp")
EMPLOYMENT_TYPES = ("full_time", "part_time", "contractor", "intern")
EXPIRING_DAYS = 30
_PHONE = re.compile(r"^\+?[0-9 ()\-]{7,20}$")
_EMAIL = re.compile(r"^[^@\s]+@[^@\s]+\.[^@\s]+$")


class PeopleError(Exception):
    def __init__(self, code: str, message: str) -> None:
        super().__init__(message)
        self.code = code


class Cipher(Protocol):
    def encrypt(self, text: str) -> str: ...
    def decrypt(self, token: str) -> str: ...


class FernetCipher:
    """AES (Fernet) with a key from Secret Manager (FIELDOS_PII_KEY)."""

    def __init__(self, key: str) -> None:
        from cryptography.fernet import Fernet

        self._f = Fernet(key.encode())

    def encrypt(self, text: str) -> str:
        return self._f.encrypt(text.encode()).decode()

    def decrypt(self, token: str) -> str:
        return self._f.decrypt(token.encode()).decode()


class AccountExists(Exception):
    pass


class Accounts(Protocol):
    def create_user(self, email: str, display_name: str) -> str: ...
    def set_password(self, uid: str, password: str) -> None: ...
    def delete_user(self, uid: str) -> None: ...


class FirebaseAccounts:
    def create_user(self, email: str, display_name: str) -> str:
        from firebase_admin import auth

        try:
            return auth.create_user(email=email, display_name=display_name, email_verified=False).uid
        except auth.EmailAlreadyExistsError as e:
            raise AccountExists(email) from e

    def set_password(self, uid: str, password: str) -> None:
        from firebase_admin import auth

        auth.update_user(uid, password=password, email_verified=True)

    def delete_user(self, uid: str) -> None:
        from firebase_admin import auth

        auth.delete_user(uid)


def valid_national_id(v: str) -> bool:
    """Turkish identity number: 11 digits, no leading zero, two check digits."""
    if not re.fullmatch(r"[1-9]\d{10}", v):
        return False
    d = [int(c) for c in v]
    if ((sum(d[0:9:2]) * 7 - sum(d[1:8:2])) % 10) != d[9]:
        return False
    return sum(d[:10]) % 10 == d[10]


def password_problem(pw: str) -> str | None:
    if len(pw) < 8:
        return "too_short"
    if len(pw) > 128:
        return "too_long"
    if not re.search(r"[^\W\d_]", pw) or not re.search(r"\d", pw):
        return "letter_and_digit"
    return None


def token_hash(token: str) -> str:
    return hashlib.sha256(token.encode()).hexdigest()


def document_status(expires_on: date | None, today: date) -> str:
    if expires_on is None:
        return "none"
    days = (expires_on - today).days
    if days < 0:
        return "expired"
    return "expiring" if days <= EXPIRING_DAYS else "valid"


@dataclass
class DocumentView:
    doc: EmployeeDocument
    status: str


@dataclass
class Card:
    uid: str
    display_name: str
    email: str | None
    role: str
    profile: Profile
    manager_name: str | None
    show_contact: bool
    show_sensitive: bool
    documents: list[DocumentView] | None  # None: the viewer only gets the counts
    expired: int
    expiring: int
    total: int
    can: dict[str, bool] = field(default_factory=dict)


@dataclass
class CreatedLink:
    uid: str
    link: str
    expires_at: datetime
    emailed: bool


@dataclass
class SetupInfo:
    email: str
    display_name: str
    organization_name: str
    expires_at: datetime


class PeopleService:
    def __init__(
        self,
        repo: PeopleRepository,
        members: Callable[[str], list],
        teams: Callable[[str], list],
        now: Callable[[], datetime] = lambda: datetime.now(UTC),
    ) -> None:
        self.repo = repo
        self.members = members  # org id -> [MemberView]
        self.teams = teams  # org id -> [Team]
        self.now = now
        self.cipher: Cipher | None = None
        self.blobs = None  # BlobStore
        self.accounts: Accounts | None = None
        self.organizations = None  # OrganizationService
        self.mailer = None  # Mailer | None
        self.app_url = ""
        self.audit: Callable[..., object] | None = None

    # ---- visibility -----------------------------------------------------------------------------

    def _member(self, org_id: str, uid: str):
        m = next((m for m in self.members(org_id) if m.uid == uid), None)
        if m is None:
            raise PeopleError("not_found", "Person not found")
        return m

    def _team_mates(self, org_id: str, uid: str) -> set[str]:
        out: set[str] = set()
        for t in self.teams(org_id):
            if t.leader_uid == uid or uid in t.member_uids:
                out |= set(t.member_uids) | ({t.leader_uid} if t.leader_uid else set())
        return out

    def _sees(self, principal: Principal, permission: str, org_id: str, uid: str) -> bool:
        if principal.uid == uid:
            return True
        scope = principal.scope(permission)
        if scope == ALL:
            return True
        return scope == TEAM and uid in self._team_mates(org_id, principal.uid)

    def _log(self, principal: Principal, action: str, target: str, **details) -> None:
        if self.audit:
            self.audit(principal, action, "profile", target=target, details=details)

    # ---- card -----------------------------------------------------------------------------------

    def card(self, principal: Principal, uid: str) -> Card:
        org_id = principal.require_organization()
        member = self._member(org_id, uid)
        if not self._sees(principal, "employees.view", org_id, uid):
            raise PeopleError("forbidden", "Cannot view this person")
        own = principal.uid == uid
        profile = self.repo.profile(org_id, uid)
        if profile.mobile is None and getattr(member, "phone", None):
            profile.mobile = member.phone
        show_contact = self._sees(principal, "employees.contact", org_id, uid)
        sensitive = principal.can("employees.sensitive")
        if not show_contact:
            profile.mobile = profile.personal_email = profile.address = None
            profile.emergency_name = profile.emergency_relation = profile.emergency_phone = None
        profile.national_id_enc = None
        if not sensitive:
            profile.national_id_last3 = profile.birth_date = profile.license_class = None
        today = self.now().date()
        docs = sorted(self.repo.documents(org_id, uid), key=lambda d: d.uploaded_at, reverse=True)
        views = [DocumentView(d, document_status(d.expires_on, today)) for d in docs]
        manager = (
            next((m.display_name for m in self.members(org_id) if m.uid == profile.manager_uid), None)
            if profile.manager_uid
            else None
        )
        return Card(
            uid=uid,
            display_name=member.display_name,
            email=member.email,
            role=member.role,
            profile=profile,
            manager_name=manager,
            show_contact=show_contact,
            show_sensitive=sensitive,
            documents=views if (sensitive or own) else None,
            expired=sum(v.status == "expired" for v in views),
            expiring=sum(v.status == "expiring" for v in views),
            total=len(views),
            can={
                "edit_work": principal.can("employees.position"),
                "edit_contact": own or (show_contact and principal.can("employees.position")),
                "edit_sensitive": sensitive,
                "manage_documents": sensitive,
                "password_link": principal.can("employees.invite") and not own,
            },
        )

    def update(self, principal: Principal, uid: str, changes: dict) -> Card:
        """[changes]: optional sections work / contact / emergency / sensitive, each a dict of fields."""
        org_id = principal.require_organization()
        member = self._member(org_id, uid)
        card = self.card(principal, uid)
        p = self.repo.profile(org_id, uid)
        if p.mobile is None and getattr(member, "phone", None):
            p.mobile = member.phone
        done: list[str] = []
        if (w := changes.get("work")) is not None:
            if not card.can["edit_work"]:
                raise PeopleError("forbidden", "Cannot change work details")
            self._apply_work(org_id, p, w)
            done.append("work")
        for section in ("contact", "emergency"):
            if (c := changes.get(section)) is not None:
                if not card.can["edit_contact"]:
                    raise PeopleError("forbidden", "Cannot change contact details")
                (self._apply_contact if section == "contact" else self._apply_emergency)(p, c)
                done.append(section)
        if (s := changes.get("sensitive")) is not None:
            if not card.can["edit_sensitive"]:
                raise PeopleError("forbidden", "Cannot change identity details")
            self._apply_sensitive(p, s)
            done.append("sensitive")
        if not done:
            return card
        self.repo.save_profile(org_id, p, principal.uid, self.now())
        if "contact" in done:
            self.repo.set_member_phone(org_id, uid, p.mobile)
        # Values stay out of the log (KVKK): only which parts changed.
        self._log(principal, "profile.updated", member.display_name, sections=", ".join(done))
        return self.card(principal, uid)

    @staticmethod
    def _text(d: dict, key: str, limit: int) -> str | None:
        v = d.get(key)
        if v is None:
            return None
        v = str(v).strip()
        if len(v) > limit:
            raise PeopleError("invalid", f"{key} is too long")
        return v or None

    @staticmethod
    def _date(d: dict, key: str) -> date | None:
        v = d.get(key)
        if not v:
            return None
        try:
            return date.fromisoformat(str(v))
        except ValueError as e:
            raise PeopleError("invalid", f"{key} must be YYYY-MM-DD") from e

    def _phone(self, d: dict, key: str) -> str | None:
        v = self._text(d, key, 20)
        if v and not _PHONE.match(v):
            raise PeopleError("invalid", f"{key} is not a phone number")
        return v

    def _apply_work(self, org_id: str, p: Profile, w: dict) -> None:
        p.position = self._text(w, "position", 80)
        p.department = self._text(w, "department", 80)
        p.employee_no = self._text(w, "employee_no", 40)
        p.start_date = self._date(w, "start_date")
        et = w.get("employment_type") or None
        if et is not None and et not in EMPLOYMENT_TYPES:
            raise PeopleError("invalid", "Unknown employment type")
        p.employment_type = et
        mgr = w.get("manager_uid") or None
        if mgr is not None:
            if mgr == p.uid:
                raise PeopleError("invalid", "A person cannot report to themselves")
            self._member(org_id, mgr)
        p.manager_uid = mgr

    def _apply_contact(self, p: Profile, c: dict) -> None:
        p.mobile = self._phone(c, "mobile")
        email = self._text(c, "personal_email", 120)
        if email and not _EMAIL.match(email):
            raise PeopleError("invalid", "personal_email is not an e-mail address")
        p.personal_email = email
        p.address = self._text(c, "address", 300)

    def _apply_emergency(self, p: Profile, e: dict) -> None:
        p.emergency_name = self._text(e, "name", 80)
        p.emergency_relation = self._text(e, "relation", 40)
        p.emergency_phone = self._phone(e, "phone")

    def _apply_sensitive(self, p: Profile, s: dict) -> None:
        if "national_id" in s:  # absent: keep; empty: clear
            nid = re.sub(r"\s", "", str(s.get("national_id") or ""))
            if not nid:
                p.national_id_enc = p.national_id_last3 = None
            else:
                if not valid_national_id(nid):
                    raise PeopleError("invalid", "national_id is not a valid identity number")
                if self.cipher is None:
                    raise PeopleError("not_configured", "Encryption key is not set")
                p.national_id_enc, p.national_id_last3 = self.cipher.encrypt(nid), nid[-3:]
        birth = self._date(s, "birth_date")
        if birth and not (date(1900, 1, 1) <= birth <= self.now().date()):
            raise PeopleError("invalid", "birth_date is out of range")
        p.birth_date = birth
        p.license_class = self._text(s, "license_class", 20)

    def reveal_national_id(self, principal: Principal, uid: str) -> str | None:
        org_id = principal.require_organization()
        member = self._member(org_id, uid)
        if not principal.can("employees.sensitive"):
            raise PeopleError("forbidden", "Cannot view identity details")
        p = self.repo.profile(org_id, uid)
        if not p.national_id_enc:
            return None
        if self.cipher is None:
            raise PeopleError("not_configured", "Encryption key is not set")
        self._log(principal, "profile.national_id_viewed", member.display_name)
        return self.cipher.decrypt(p.national_id_enc)

    # ---- documents ------------------------------------------------------------------------------

    def add_document(
        self,
        principal: Principal,
        uid: str,
        *,
        title: str,
        expires_on: date | None,
        data: bytes,
        content_type: str,
    ) -> EmployeeDocument:
        org_id = principal.require_organization()
        member = self._member(org_id, uid)
        if not principal.can("employees.sensitive"):
            raise PeopleError("forbidden", "Cannot add documents")
        title = title.strip()
        if not 1 <= len(title) <= 80:
            raise PeopleError("invalid", "Title must be 1-80 characters")
        if content_type not in DOCUMENT_TYPES:
            raise PeopleError("unsupported", "Send a PDF, JPEG, PNG or WebP file")
        if not data or len(data) > MAX_DOCUMENT:
            raise PeopleError("too_large", "File must be 1 byte - 5 MB")
        if len(self.repo.documents(org_id, uid)) >= MAX_DOCUMENTS:
            raise PeopleError("conflict", "Too many documents for one person")
        if self.blobs is None:
            raise PeopleError("not_configured", "File storage is not available")
        doc = EmployeeDocument(
            id=uuid.uuid4().hex,
            organization_id=org_id,
            uid=uid,
            title=title,
            expires_on=expires_on,
            content_type=content_type,
            size=len(data),
            uploaded_at=self.now(),
            uploaded_by=principal.uid,
        )
        self.blobs.put(org_id, f"doc-{doc.id}", data, content_type)
        self.repo.save_document(doc)
        self._log(principal, "profile.document_added", member.display_name, document=title)
        return doc

    def _own_document(self, org_id: str, uid: str, doc_id: str) -> EmployeeDocument:
        doc = self.repo.document(org_id, doc_id)
        if doc is None or doc.uid != uid:
            raise PeopleError("not_found", "Document not found")
        return doc

    def open_document(self, principal: Principal, uid: str, doc_id: str) -> tuple[bytes, str, str]:
        org_id = principal.require_organization()
        member = self._member(org_id, uid)
        if principal.uid != uid and not principal.can("employees.sensitive"):
            raise PeopleError("forbidden", "Cannot open documents")
        doc = self._own_document(org_id, uid, doc_id)
        blob = self.blobs.get(org_id, f"doc-{doc.id}") if self.blobs else None
        if blob is None:
            raise PeopleError("not_found", "Document not found")
        if principal.uid != uid:
            self._log(principal, "profile.document_opened", member.display_name, document=doc.title)
        return blob[0], blob[1], doc.title

    def delete_document(self, principal: Principal, uid: str, doc_id: str) -> None:
        org_id = principal.require_organization()
        member = self._member(org_id, uid)
        if not principal.can("employees.sensitive"):
            raise PeopleError("forbidden", "Cannot delete documents")
        doc = self._own_document(org_id, uid, doc_id)
        self.repo.delete_document(org_id, doc.id)
        if self.blobs:
            self.blobs.delete(org_id, f"doc-{doc.id}")
        self._log(principal, "profile.document_deleted", member.display_name, document=doc.title)

    def check_documents(self, notify: Callable[[EmployeeDocument, str], None]) -> int:
        """Periodic: one alert per document and stage (30 days, 7 days, expired). Returns alerts sent."""
        from app.modules.vehicles.service import alert_stage

        today = self.now().date()
        sent = 0
        for doc in self.repo.all_documents():
            stage = alert_stage(doc.expires_on, today) if doc.expires_on else None
            marker = f"{doc.expires_on}:{stage}"
            if stage is None or doc.alert == marker:
                continue
            notify(doc, stage)
            self.repo.mark_document_alert(doc.organization_id, doc.id, marker)
            sent += 1
        return sent

    # ---- accounts and password links ------------------------------------------------------------

    def create_account(
        self,
        principal: Principal,
        organization_id: str,
        *,
        display_name: str,
        email: str,
        role: str,
        phone: str | None = None,
        team_id: str | None = None,
        position: str | None = None,
        department: str | None = None,
        send_email: bool = False,
    ) -> CreatedLink:
        from app.modules.organizations.repository import Member
        from app.modules.organizations.service import may_grant

        orgs = self.organizations
        if principal.organization_id != organization_id or not principal.can("employees.invite"):
            raise PeopleError("forbidden", "Role cannot create accounts")
        if orgs is None or self.accounts is None:
            raise PeopleError("not_configured", "Accounts are not available")
        resolved = orgs._role(organization_id, role)
        if resolved is None:
            raise PeopleError("invalid", "Role not found")
        if not may_grant(principal, role, resolved):
            raise PeopleError("forbidden", "Role cannot be given by this user")
        if resolved.app == CUSTOMER_APP:
            raise PeopleError("invalid", "Customers join with an invite code")
        if orgs.seats and not orgs.seats(organization_id):
            raise PeopleError("plan_limit", "The plan's user limit is reached")
        org = orgs.repo.get_organization(organization_id)
        if org is None:
            raise PeopleError("not_found", "Organization not found")
        name = display_name.strip()
        if not 1 <= len(name) <= 80:
            raise PeopleError("invalid", "Name must be 1-80 characters")
        email = email.strip().lower()
        if not _EMAIL.match(email):
            raise PeopleError("invalid", "Not an e-mail address")
        phone = self._phone({"p": phone}, "p")
        if team_id and orgs.repo.team_name(organization_id, team_id) is None:
            raise PeopleError("invalid", "Team not found")
        try:
            uid = self.accounts.create_user(email, name)
        except AccountExists as e:
            raise PeopleError("email_taken", "An account with this e-mail already exists") from e
        now = self.now()
        try:
            orgs.repo.add_member(Member(uid, organization_id, email, name, role, now), team_id)
            orgs.claims.set_claims(uid, organization_id, role)
            p = Profile(uid=uid, mobile=phone)
            p.position = self._text({"v": position}, "v", 80)
            p.department = self._text({"v": department}, "v", 80)
            self.repo.save_profile(organization_id, p, principal.uid, now)
            if phone:
                self.repo.set_member_phone(organization_id, uid, phone)
        except Exception:
            self.accounts.delete_user(uid)  # no half-made account the admin cannot see
            raise
        if self.audit:
            self.audit(
                principal,
                "account.created",
                "account",
                target=name,
                details={"role": resolved.name, "email": email},
            )
        return self._new_link(principal, uid, organization_id, email, name, org.name, send_email)

    def password_link(self, principal: Principal, uid: str, send_email: bool = False) -> CreatedLink:
        from app.modules.organizations.service import may_grant

        org_id = principal.require_organization()
        member = self._member(org_id, uid)
        if not principal.can("employees.invite") or principal.uid == uid:
            raise PeopleError("forbidden", "Cannot create a password link")
        orgs = self.organizations
        resolved = orgs._role(org_id, member.role) if orgs else None
        if resolved is not None and not may_grant(principal, member.role, resolved):
            raise PeopleError("forbidden", "Cannot create a link for this person")
        if not member.email:
            raise PeopleError("invalid", "Person has no e-mail")
        org = orgs.repo.get_organization(org_id) if orgs else None
        if self.audit:
            self.audit(principal, "account.password_link", "account", target=member.display_name, details={})
        return self._new_link(
            principal, uid, org_id, member.email, member.display_name, org.name if org else "", send_email
        )

    def _new_link(
        self, principal: Principal, uid: str, org_id: str, email: str, name: str, org_name: str, send: bool
    ) -> CreatedLink:
        now = self.now()
        self.repo.revoke_setups(uid, now)  # one valid link per person
        token = secrets.token_urlsafe(32)
        setup = PasswordSetup(
            token_hash(token), uid, org_id, email, name, principal.uid, now, now + SETUP_TTL
        )
        self.repo.save_setup(setup)
        link = f"{self.app_url.rstrip('/')}/sifre/{token}"
        emailed = False
        if send and self.mailer is not None:
            from app.core.mail import Mail

            until = setup.expires_at.strftime("%d.%m.%Y %H:%M")
            text = (
                f"Merhaba {name},\n\n{org_name} seni FieldOS'a ekledi. Giriş yapmadan önce şifreni belirle:\n"
                f"{link}\n\nBağlantı {until} (UTC) tarihine kadar geçerli ve tek kullanımlık.\n"
            )
            html = (
                f"<p>Merhaba {_esc(name)},</p><p>{_esc(org_name)} seni FieldOS'a ekledi. Giriş yapmadan önce "
                f'şifreni belirle:</p><p><a href="{link}">Şifremi belirle</a></p>'
                f"<p>Bağlantı {until} (UTC) tarihine kadar geçerli ve tek kullanımlık.</p>"
            )
            try:
                self.mailer.send(Mail([email], "FieldOS hesabın hazır: şifreni belirle", text, html))
                emailed = True
            except Exception:  # noqa: BLE001 - the link is still shown to the admin
                emailed = False
        return CreatedLink(uid, link, setup.expires_at, emailed)

    def _valid_setup(self, token: str) -> PasswordSetup:
        s = self.repo.setup(token_hash(token))
        if s is None or s.used_at or s.revoked_at or s.expires_at <= self.now():
            raise PeopleError("gone", "This link is no longer valid")
        return s

    def setup_info(self, token: str) -> SetupInfo:
        s = self._valid_setup(token)
        org = self.organizations.repo.get_organization(s.organization_id) if self.organizations else None
        return SetupInfo(s.email, s.display_name, org.name if org else "", s.expires_at)

    def complete_setup(self, token: str, password: str) -> str:
        """Sets the password; returns the e-mail so the client can sign in right away."""
        s = self._valid_setup(token)
        if (problem := password_problem(password)) is not None:
            raise PeopleError("weak_password", problem)
        if self.accounts is None:
            raise PeopleError("not_configured", "Accounts are not available")
        self.accounts.set_password(s.uid, password)
        self.repo.use_setup(s.token_hash, self.now())
        return s.email


def _esc(s: str) -> str:
    import html

    return html.escape(s)
