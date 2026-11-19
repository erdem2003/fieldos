"""Notification titles in the recipient's app language (Turkish by default, English on request).
The phone reports its language when it registers for push (POST /v1/me/devices)."""

LANGUAGES = ("tr", "en")

_TEXTS: dict[str, tuple[str, str]] = {  # key: (Turkish, English)
    "assigned": ("Yeni görev", "New job"),
    "vehicle_due": ("{p}: {what} {days} gün sonra", "{p}: {what} in {days} days"),
    "vehicle_overdue": ("{p}: {what} tarihi geçti", "{p}: {what} is overdue"),
    "vehicle_inspection": ("muayene", "inspection"),
    "vehicle_insurance": ("sigorta", "insurance"),
    "vehicle_service": ("bakım", "service"),
    "vehicle_body": ("Son tarih {d}", "Due {d}"),
    "document_due": ("{p}: {what} {days} gün sonra bitiyor", "{p}: {what} expires in {days} days"),
    "stock_low": ("Kritik stok: {i}", "Low stock: {i}"),
    "stock_low_body": ("{w}: {q} kaldı (kritik seviye {m})", "{w}: {q} left (critical level {m})"),
    "document_expired": ("{p}: {what} süresi doldu", "{p}: {what} has expired"),
    "assigned_critical": ("Yeni kritik görev", "New critical job"),
    "critical_unassigned": ("Kritik iş atanmadı", "Critical job unassigned"),
    "blocked": ("{n} engellendi", "{n} is blocked"),
    "pending_review": ("{n} onay bekliyor", "{n} is awaiting review"),
    "returned": ("{n} düzeltmeye geri gönderildi", "{n} was sent back for fixes"),
    "cancelled": ("{n} iptal edildi", "{n} was cancelled"),
    "approved": ("{n} onaylandı", "{n} was approved"),
    "sla_overdue": ("SLA aşıldı: {n}", "SLA missed: {n}"),
    "sla_warning": ("SLA riski: 30 dk kaldı", "SLA risk: 30 min left"),
    "sla_missed": ("aşıldı", "missed"),
    "sla_hours": ("{h} sa {m} dk", "{h} h {m} min"),
    "sla_minutes": ("{m} dk", "{m} min"),
    "request_assigned": ("Talebinize ekip atandı", "A team was assigned to your request"),
    "request_on_the_way": ("Ekip yola çıktı", "The team is on the way"),
    "request_completed": ("Talebiniz tamamlandı", "Your request is completed"),
    "request_cancelled": ("Talebiniz iptal edildi", "Your request was cancelled"),
}


def text(key: str, lang: str | None, **args) -> str:
    tr, en = _TEXTS[key]
    return (en if lang == "en" else tr).format(**args)
