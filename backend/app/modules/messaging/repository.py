"""Firestore storage for conversations (see service.py for the layout)."""

from __future__ import annotations

from datetime import datetime

from app.modules.messaging.service import Conversation, Message, Read


def _conv(doc_id: str, d: dict) -> Conversation:
    return Conversation(
        id=doc_id,
        kind=d.get("kind", ""),
        ref_id=d.get("refId", ""),
        seq=int(d.get("seq", 0)),
        user_seq=int(d.get("userSeq", 0)),
        last_text=d.get("lastText"),
        last_sender_uid=d.get("lastSenderUid"),
        last_system=bool(d.get("lastSystem", False)),
        last_at=d.get("lastAt"),
    )


def _msg(d: dict) -> Message:
    return Message(
        seq=int(d["seq"]),
        sender_uid=d.get("senderUid"),
        text=d.get("text", ""),
        at=d["at"],
        event=d.get("event") or {},
        client_id=d.get("clientId"),
        photo_id=d.get("photoId"),
    )


class FirestoreMessagingRepository:
    def __init__(self, client) -> None:
        self.db = client

    def _col(self, org_id: str):
        return self.db.collection("organizations").document(org_id).collection("conversations")

    def get(self, org_id: str, conv_id: str) -> Conversation | None:
        snap = self._col(org_id).document(conv_id).get()
        return _conv(snap.id, snap.to_dict()) if snap.exists else None

    def get_many(self, org_id: str, ids: list[str]) -> dict[str, Conversation]:
        if not ids:
            return {}
        refs = [self._col(org_id).document(i) for i in ids]
        return {s.id: _conv(s.id, s.to_dict()) for s in self.db.get_all(refs) if s.exists}

    def recent(self, org_id: str, limit: int) -> list[Conversation]:
        from google.cloud import firestore

        query = self._col(org_id).order_by("lastAt", direction=firestore.Query.DESCENDING).limit(limit)
        return [_conv(d.id, d.to_dict()) for d in query.stream()]

    def append(self, org_id: str, conv_id: str, kind: str, ref_id: str, message: Message):
        from google.cloud import firestore

        ref = self._col(org_id).document(conv_id)

        @firestore.transactional
        def run(tx):
            snap = ref.get(transaction=tx)
            d = snap.to_dict() if snap.exists else {}
            sent = ref.collection("clientIds").document(message.client_id) if message.client_id else None
            if sent is not None:
                prior = sent.get(transaction=tx)
                if prior.exists:
                    old = (
                        ref.collection("messages")
                        .document(f"{int(prior.get('seq')):08d}")
                        .get(transaction=tx)
                    )
                    repeat = _msg(old.to_dict())
                    repeat.repeat = True
                    return _conv(conv_id, d), repeat
            seq = int(d.get("seq", 0)) + 1
            person = message.sender_uid is not None
            user_seq = int(d.get("userSeq", 0)) + (1 if person else 0)
            msg = Message(
                seq, message.sender_uid, message.text, message.at, message.event, photo_id=message.photo_id
            )
            tx.set(
                ref.collection("messages").document(f"{seq:08d}"),
                {
                    "seq": seq,
                    "senderUid": msg.sender_uid,
                    "text": msg.text,
                    "clientId": message.client_id,
                    "at": msg.at,
                    "event": msg.event or None,
                    "photoId": msg.photo_id,
                },
            )
            tx.set(
                ref,
                {
                    "kind": kind,
                    "refId": ref_id,
                    "seq": seq,
                    "userSeq": user_seq,
                    "lastText": msg.text or ("📷" if msg.photo_id else ""),
                    "lastSenderUid": msg.sender_uid,
                    "lastSystem": not person,
                    "lastAt": msg.at,
                },
                merge=True,
            )
            if sent is not None:
                tx.set(sent, {"seq": seq, "at": msg.at})
            if person:
                tx.set(
                    ref.collection("reads").document(msg.sender_uid),
                    {"seq": seq, "userSeq": user_seq, "at": msg.at},
                )
            conv = _conv(conv_id, {**d, "kind": kind, "refId": ref_id, "seq": seq, "userSeq": user_seq})
            conv.last_text, conv.last_sender_uid, conv.last_system, conv.last_at = (
                msg.text,
                msg.sender_uid,
                not person,
                msg.at,
            )
            return conv, msg

        return run(self.db.transaction())

    def messages(self, org_id: str, conv_id: str, before: int | None, limit: int) -> list[Message]:
        from google.cloud import firestore

        query = self._col(org_id).document(conv_id).collection("messages")
        if before is not None:
            query = query.where("seq", "<", before)
        docs = query.order_by("seq", direction=firestore.Query.DESCENDING).limit(limit).stream()
        return sorted((_msg(d.to_dict()) for d in docs), key=lambda m: m.seq)

    def reads(self, org_id: str, conv_id: str) -> list[Read]:
        docs = self._col(org_id).document(conv_id).collection("reads").stream()
        return [Read(d.id, int(d.get("seq") or 0), int(d.get("userSeq") or 0)) for d in docs]

    def reads_of(self, org_id: str, uid: str, conv_ids: list[str]) -> dict[str, Read]:
        if not conv_ids:
            return {}
        refs = [self._col(org_id).document(c).collection("reads").document(uid) for c in conv_ids]
        out = {}
        for s in self.db.get_all(refs):
            if s.exists:
                d = s.to_dict()
                out[s.reference.parent.parent.id] = Read(uid, int(d.get("seq", 0)), int(d.get("userSeq", 0)))
        return out

    def mark_read(self, org_id: str, conv_id: str, read: Read, at: datetime) -> None:
        ref = self._col(org_id).document(conv_id).collection("reads").document(read.uid)
        current = ref.get()
        if current.exists and int(current.get("seq") or 0) >= read.seq:
            return  # markers only move forward
        ref.set({"seq": read.seq, "userSeq": read.user_seq, "at": at})
