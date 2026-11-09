"""Outgoing e-mail over plain SMTP, so any provider works (Brevo, Gmail app password, Mailgun, ...).

Settings: FIELDOS_SMTP_HOST, FIELDOS_SMTP_PORT (587), FIELDOS_SMTP_USER, FIELDOS_SMTP_PASSWORD,
FIELDOS_SMTP_FROM ("FieldOS <rapor@example.com>"). Without a host nothing is sent.
"""

from __future__ import annotations

import smtplib
import ssl
from dataclasses import dataclass, field
from email.message import EmailMessage
from typing import Protocol


@dataclass
class Attachment:
    name: str
    data: bytes
    mime: str = "text/csv"


@dataclass
class Mail:
    to: list[str]
    subject: str
    text: str
    html: str
    attachments: list[Attachment] = field(default_factory=list)


class Mailer(Protocol):
    def send(self, mail: Mail) -> None: ...


class MailError(Exception):
    pass


class SmtpMailer:
    def __init__(
        self, host: str, port: int, user: str, password: str, sender: str, timeout: float = 30
    ) -> None:
        self.host, self.port, self.user, self.password, self.sender, self.timeout = (
            host,
            port,
            user,
            password,
            sender,
            timeout,
        )

    def send(self, mail: Mail) -> None:
        msg = EmailMessage()
        msg["From"] = self.sender
        msg["To"] = ", ".join(mail.to)
        msg["Subject"] = mail.subject
        msg.set_content(mail.text)
        msg.add_alternative(mail.html, subtype="html")
        for a in mail.attachments:
            main, sub = a.mime.split("/", 1)
            msg.add_attachment(a.data, maintype=main, subtype=sub, filename=a.name)
        try:
            if self.port == 465:
                with smtplib.SMTP_SSL(
                    self.host, self.port, timeout=self.timeout, context=ssl.create_default_context()
                ) as s:
                    self._login_and_send(s, msg)
            else:
                with smtplib.SMTP(self.host, self.port, timeout=self.timeout) as s:
                    s.starttls(context=ssl.create_default_context())
                    self._login_and_send(s, msg)
        except (smtplib.SMTPException, OSError) as e:
            raise MailError(f"SMTP failed: {e.__class__.__name__}") from e

    def _login_and_send(self, s: smtplib.SMTP, msg: EmailMessage) -> None:
        if self.user:
            s.login(self.user, self.password)
        s.send_message(msg)


class MemoryMailer:
    """Tests: keeps what would have been sent."""

    def __init__(self) -> None:
        self.sent: list[Mail] = []

    def send(self, mail: Mail) -> None:
        self.sent.append(mail)
