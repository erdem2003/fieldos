"""Work order search without a search service: each work order stores `searchTokens` — word prefixes
of its number, title, category, address and region, folded to plain ASCII ("Kadıköy" -> "kadikoy") so
users can type with or without Turkish letters. A query matches when every typed word is a prefix of
some word of the work order. Firestore narrows by the first word (array_contains); the rest is
checked in memory.
"""

from __future__ import annotations

import re

from app.modules.workorders.domain import WorkOrder

MIN_PREFIX = 2
MAX_PREFIX = 20
MAX_RESULTS_SCANNED = 300

_FOLD = str.maketrans(
    {
        "ı": "i",
        "İ": "i",
        "I": "i",
        "ş": "s",
        "Ş": "s",
        "ğ": "g",
        "Ğ": "g",
        "ü": "u",
        "Ü": "u",
        "ö": "o",
        "Ö": "o",
        "ç": "c",
        "Ç": "c",
        "â": "a",
        "î": "i",
        "û": "u",
    }
)
_WORD = re.compile(r"[a-z0-9]+")


def fold(text: str) -> str:
    return text.translate(_FOLD).lower()


def words(text: str) -> list[str]:
    return _WORD.findall(fold(text))


def search_tokens(wo: WorkOrder) -> list[str]:
    source = " ".join([wo.number, wo.title, wo.category, wo.location.address, wo.location.region or ""])
    out: set[str] = set()
    for w in words(source):
        # "wo-0021" also matches "0021" and "21".
        variants = {w, w.lstrip("0")} if w.isdigit() else {w}
        for v in variants:
            for n in range(MIN_PREFIX, min(len(v), MAX_PREFIX) + 1):
                out.add(v[:n])
            if 0 < len(v) < MIN_PREFIX:
                out.add(v)
    return sorted(out)


def query_words(text: str) -> list[str]:
    """Typed words, longest first (the most selective one narrows the Firestore query)."""
    found = [w[:MAX_PREFIX] for w in words(text) if len(w) >= MIN_PREFIX or w.isdigit()]
    return sorted(dict.fromkeys(found), key=len, reverse=True)


def matches(wo: WorkOrder, typed: list[str]) -> bool:
    tokens = set(search_tokens(wo))
    return all(w in tokens for w in typed)
