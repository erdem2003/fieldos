"""Single firebase-admin initialization (Application Default Credentials)."""

import firebase_admin


def ensure_firebase_app(project_id: str) -> firebase_admin.App:
    if not firebase_admin._apps:
        return firebase_admin.initialize_app(options={"projectId": project_id})
    return firebase_admin.get_app()


def firestore_client(project_id: str):
    from firebase_admin import firestore

    return firestore.client(ensure_firebase_app(project_id))
