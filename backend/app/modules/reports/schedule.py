"""Scheduled e-mail reports (Figma: Web · Ayarlar · E-posta raporları).

Weekly (Monday 08:00, last 7 days) and / or monthly (1st 08:00, previous month), in the organization's
time zone, to up to 10 addresses. The mail carries the summary numbers; tables come as a CSV attachment
that opens in Excel. Sent over SMTP (core/mail.py); without SMTP settings nothing is sent.

Firestore: organizations/{orgId}.reportSchedule = {weekly, monthly, recipients, sections,
lastSentAt, lastSentCount, weeklyKey, monthlyKey}
"""

from __future__ import annotations

import csv
import html
import io
import re
from collections.abc import Callable
from dataclasses import dataclass, field, replace
from datetime import UTC, date, datetime, timedelta
from typing import Protocol
from zoneinfo import ZoneInfo

from app.core.mail import Attachment, Mail, Mailer, MailError
from app.core.security import Principal, Role

MANAGERS = frozenset({Role.COMPANY_ADMIN, Role.OPERATIONS_MANAGER})
SECTIONS = ("summary", "teams", "overdue", "assets", "csv")
MAX_RECIPIENTS = 10
SEND_HOUR = 8
EMAIL = re.compile(r"^[^@\s]+@[^@\s]+\.[^@\s]+$")


class ScheduleError(Exception):
    def __init__(self, code: str, message: str) -> None:
        super().__init__(message)
        self.code = code


@dataclass
class Schedule:
    weekly: bool = False
    monthly: bool = False
    recipients: list[str] = field(default_factory=list)
    sections: list[str] = field(default_factory=lambda: ["summary", "teams", "overdue", "csv"])
    last_sent_at: datetime | None = None
    last_sent_count: int = 0
    weekly_key: str | None = None  # "2026-W45": that week's report is out
    monthly_key: str | None = None  # "2026-10"


class ScheduleRepository(Protocol):
    def get(self, org_id: str) -> Schedule: ...
    def save(self, org_id: str, s: Schedule) -> None: ...
    def all(self) -> list[tuple[str, Schedule]]: ...


class FirestoreScheduleRepository:
    def __init__(self, client) -> None:
        self.db = client

    @staticmethod
    def _from(d: dict | None) -> Schedule:
        d = d or {}
        return Schedule(
            weekly=bool(d.get("weekly")),
            monthly=bool(d.get("monthly")),
            recipients=list(d.get("recipients") or []),
            sections=list(d.get("sections") or Schedule().sections),
            last_sent_at=d.get("lastSentAt"),
            last_sent_count=int(d.get("lastSentCount") or 0),
            weekly_key=d.get("weeklyKey"),
            monthly_key=d.get("monthlyKey"),
        )

    def get(self, org_id: str) -> Schedule:
        snap = self.db.collection("organizations").document(org_id).get(field_paths=["reportSchedule"])
        return self._from((snap.to_dict() or {}).get("reportSchedule") if snap.exists else None)

    def save(self, org_id: str, s: Schedule) -> None:
        self.db.collection("organizations").document(org_id).update(
            {
                "reportSchedule": {
                    "weekly": s.weekly,
                    "monthly": s.monthly,
                    "recipients": s.recipients,
                    "sections": s.sections,
                    "lastSentAt": s.last_sent_at,
                    "lastSentCount": s.last_sent_count,
                    "weeklyKey": s.weekly_key,
                    "monthlyKey": s.monthly_key,
                }
            }
        )

    def all(self) -> list[tuple[str, Schedule]]:
        out = []
        for snap in self.db.collection("organizations").select(["reportSchedule"]).stream():
            d = (snap.to_dict() or {}).get("reportSchedule")
            if d and (d.get("weekly") or d.get("monthly")):
                out.append((snap.id, self._from(d)))
        return out


class MemoryScheduleRepository:
    def __init__(self) -> None:
        self.items: dict[str, Schedule] = {}

    def get(self, org_id: str) -> Schedule:
        return replace(self.items.get(org_id, Schedule()))

    def save(self, org_id: str, s: Schedule) -> None:
        self.items[org_id] = replace(s)

    def all(self) -> list[tuple[str, Schedule]]:
        return [(o, replace(s)) for o, s in self.items.items() if s.weekly or s.monthly]


def _system(org_id: str) -> Principal:
    return Principal(uid="system", email=None, organization_id=org_id, role=Role.COMPANY_ADMIN)


_FONT = "font-family:sans-serif"


def _pct(value: int | None) -> str:
    return f"%{value}" if value is not None else "—"


def _html_table(title: str, rows: list[tuple[str, str]]) -> str:
    cells = "".join(
        f"<tr><td style='padding:4px 16px 4px 0;color:#555'>{html.escape(k)}</td>"
        f"<td style='padding:4px 0'>{html.escape(v)}</td></tr>"
        for k, v in rows
    )
    return (
        f"<h3 style='margin:20px 0 8px;{_FONT}'>{html.escape(title)}</h3>"
        f"<table style='{_FONT};font-size:14px;border-collapse:collapse'>{cells}</table>"
    )


def _dur(minutes: int | None) -> str:
    if minutes is None:
        return "—"
    return f"{minutes // 60} sa {minutes % 60} dk" if minutes >= 60 else f"{minutes} dk"


class ReportScheduleService:
    def __init__(
        self,
        repo: ScheduleRepository,
        reports,  # ReportService
        mailer: Mailer | None,
        time_zone: Callable[[str], str],
        org_name: Callable[[str], str] = lambda org: "",
        now: Callable[[], datetime] = lambda: datetime.now(UTC),
    ) -> None:
        self.repo = repo
        self.reports = reports
        self.mailer = mailer
        self.time_zone = time_zone
        self.org_name = org_name
        self.now = now

    # --- settings ---------------------------------------------------------------------------------

    def get(self, principal: Principal) -> Schedule:
        return self.repo.get(self._manager(principal))

    def set(
        self, principal: Principal, weekly: bool, monthly: bool, recipients: list[str], sections: list[str]
    ) -> Schedule:
        org_id = self._manager(principal)
        clean = list(dict.fromkeys(r.strip().lower() for r in recipients if r.strip()))
        if len(clean) > MAX_RECIPIENTS:
            raise ScheduleError("invalid", f"At most {MAX_RECIPIENTS} recipients")
        if any(not EMAIL.match(r) for r in clean):
            raise ScheduleError("invalid", "Invalid e-mail address")
        if (weekly or monthly) and not clean:
            raise ScheduleError("invalid", "Add at least one recipient")
        s = self.repo.get(org_id)
        s.weekly, s.monthly, s.recipients = weekly, monthly, clean
        s.sections = [x for x in SECTIONS if x in sections]
        self.repo.save(org_id, s)
        return s

    def send_sample(self, principal: Principal) -> Schedule:
        """Last 7 days, now, to the saved recipients."""
        org_id = self._manager(principal)
        s = self.repo.get(org_id)
        if not s.recipients:
            raise ScheduleError("invalid", "Add at least one recipient")
        today = self._today(org_id)
        self._send(org_id, s, today - timedelta(days=7), today - timedelta(days=1), sample=True)
        return self.repo.get(org_id)

    # --- periodic ---------------------------------------------------------------------------------

    def tick(self) -> int:
        """Sends the weekly / monthly reports that are due (each once). Returns mails sent."""
        if self.mailer is None:
            return 0
        sent = 0
        for org_id, s in self.repo.all():
            local = self.now().astimezone(ZoneInfo(self.time_zone(org_id)))
            if local.hour < SEND_HOUR:
                continue
            today = local.date()
            week = f"{today.isocalendar().year}-W{today.isocalendar().week:02d}"
            if s.weekly and today.weekday() == 0 and s.weekly_key != week:
                if self._try(org_id, s, today - timedelta(days=7), today - timedelta(days=1)):
                    s = self.repo.get(org_id)
                    s.weekly_key = week
                    self.repo.save(org_id, s)
                    sent += 1
            month = f"{today.year}-{today.month:02d}"
            if s.monthly and today.day == 1 and s.monthly_key != month:
                last = today - timedelta(days=1)
                if self._try(org_id, s, last.replace(day=1), last):
                    s = self.repo.get(org_id)
                    s.monthly_key = month
                    self.repo.save(org_id, s)
                    sent += 1
        return sent

    # --- composing ----------------------------------------------------------------------------------

    def _try(self, org_id: str, s: Schedule, start: date, end: date) -> bool:
        try:
            self._send(org_id, s, start, end)
            return True
        except (ScheduleError, MailError):
            return False

    def _send(self, org_id: str, s: Schedule, start: date, end: date, sample: bool = False) -> None:
        if self.mailer is None:
            raise ScheduleError("unavailable", "E-mail is not configured (FIELDOS_SMTP_HOST)")
        mail = self.compose(org_id, s, start, end, sample)
        try:
            self.mailer.send(mail)
        except MailError as e:
            raise ScheduleError("provider", str(e)) from e
        s = self.repo.get(org_id)
        s.last_sent_at, s.last_sent_count = self.now(), len(mail.to)
        self.repo.save(org_id, s)

    def compose(self, org_id: str, s: Schedule, start: date, end: date, sample: bool = False) -> Mail:
        r = self.reports.report(_system(org_id), start, end)
        name = self.org_name(org_id) or "FieldOS"
        period = f"{start:%d.%m.%Y} – {end:%d.%m.%Y}"
        subject = f"{'[Örnek] ' if sample else ''}{name} · FieldOS raporu · {period}"
        lines: list[tuple[str, list[tuple[str, str]]]] = []
        if "summary" in s.sections:
            m = r.summary
            lines.append(
                (
                    "Özet",
                    [
                        ("Açılan iş", str(m.opened)),
                        ("Kapanan iş", str(m.completed)),
                        ("SLA uyumu", _pct(m.sla_met_pct)),
                        ("Ortalama müdahale", _dur(m.avg_response_minutes)),
                        ("Ortalama tamamlama", _dur(m.avg_completion_minutes)),
                    ],
                )
            )
        if "teams" in s.sections and r.teams:
            lines.append(
                (
                    "Ekip performansı",
                    [
                        (
                            t.name,
                            f"{t.completed} iş · SLA {_pct(t.sla_met_pct)} · "
                            f"{_dur(t.avg_completion_minutes)}",
                        )
                        for t in r.teams
                    ],
                )
            )
        if "overdue" in s.sections:
            lines.append(
                ("SLA'sı aşılan açık işler", [(w.number, w.title) for w in r.overdue[:20]] or [("—", "Yok")])
            )
        if "assets" in s.sections and r.assets:
            lines.append(("En çok arıza veren ekipman", [(n, f"{c} iş") for _, n, c in r.assets[:10]]))
        text = "\n\n".join(f"{t}\n" + "\n".join(f"  {k}: {v}" for k, v in rows) for t, rows in lines)
        body = "".join(_html_table(t, rows) for t, rows in lines)
        page = (
            f"<div><h2 style='{_FONT}'>{html.escape(name)} · {html.escape(period)}</h2>{body}"
            f"<p style='color:#777;{_FONT};font-size:12px'>FieldOS · Ayarlar → E-posta raporları</p></div>"
        )
        attachments = []
        if "csv" in s.sections:
            attachments.append(
                Attachment(f"fieldos-{start:%Y%m%d}-{end:%Y%m%d}.csv", self._csv(org_id, start, end))
            )
        return Mail(s.recipients, subject, f"{name} · {period}\n\n{text}\n", page, attachments)

    def _csv(self, org_id: str, start: date, end: date) -> bytes:
        tz = ZoneInfo(self.time_zone(org_id))
        a = datetime.combine(start, datetime.min.time(), tz).astimezone(UTC)
        b = datetime.combine(end + timedelta(days=1), datetime.min.time(), tz).astimezone(UTC)
        teams = {t.id: t.name for t in self.reports.workforce.teams(org_id)}
        out = io.StringIO()
        w = csv.writer(out, delimiter=";")
        w.writerow(
            ["No", "Başlık", "Kategori", "Öncelik", "Durum", "Ekip", "Bölge", "Açılış", "SLA", "Tamamlanma"]
        )
        for wo in sorted(self.reports.repo.created_between(org_id, a, b, 5000), key=lambda x: x.created_at):
            w.writerow(
                [
                    wo.number,
                    wo.title,
                    wo.category,
                    wo.priority.value,
                    wo.status.value,
                    teams.get(wo.team_id or "", ""),
                    wo.location.region or "",
                    wo.created_at.astimezone(tz).strftime("%d.%m.%Y %H:%M"),
                    wo.sla_due_at.astimezone(tz).strftime("%d.%m.%Y %H:%M"),
                    wo.completed_at.astimezone(tz).strftime("%d.%m.%Y %H:%M") if wo.completed_at else "",
                ]
            )
        # BOM so Excel opens Turkish letters correctly.
        return ("﻿" + out.getvalue()).encode("utf-8")

    def _today(self, org_id: str) -> date:
        return self.now().astimezone(ZoneInfo(self.time_zone(org_id))).date()

    @staticmethod
    def _manager(principal: Principal) -> str:
        org_id = principal.require_organization()
        if principal.role not in MANAGERS:
            raise ScheduleError("forbidden", "Only admins and operations managers manage e-mail reports")
        return org_id
