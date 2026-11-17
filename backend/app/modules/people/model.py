"""Data of the employee card (Figma: Çalışan kartı ve hesaplar)."""

from __future__ import annotations

from dataclasses import dataclass
from datetime import date, datetime


@dataclass
class Profile:
    """HR fields of one member. Empty fields are None; the national id is stored encrypted."""

    uid: str
    # Work (permission employees.position to change)
    position: str | None = None
    department: str | None = None
    employee_no: str | None = None
    start_date: date | None = None
    employment_type: str | None = None  # full_time | part_time | contractor | intern
    manager_uid: str | None = None
    # Contact (employees.contact, or the person)
    mobile: str | None = None
    personal_email: str | None = None
    address: str | None = None
    emergency_name: str | None = None
    emergency_relation: str | None = None
    emergency_phone: str | None = None
    # Sensitive (employees.sensitive)
    national_id_enc: str | None = None
    national_id_last3: str | None = None
    birth_date: date | None = None
    license_class: str | None = None


@dataclass
class EmployeeDocument:
    id: str
    organization_id: str
    uid: str
    title: str
    expires_on: date | None
    content_type: str
    size: int
    uploaded_at: datetime
    uploaded_by: str
    alert: str = ""  # last expiry alert sent: "<date>:<stage>"


@dataclass
class PasswordSetup:
    """A one-time link that lets a directly created account choose its password."""

    token_hash: str
    uid: str
    organization_id: str
    email: str
    display_name: str
    created_by: str
    created_at: datetime
    expires_at: datetime
    used_at: datetime | None = None
    revoked_at: datetime | None = None
