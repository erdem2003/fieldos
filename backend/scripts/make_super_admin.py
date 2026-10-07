"""Gives an existing Firebase account the platform owner role (Figma: Süper Admin).

    PYTHONPATH=. uv run python scripts/make_super_admin.py you@example.com          # grant
    PYTHONPATH=. uv run python scripts/make_super_admin.py you@example.com --revoke # take back

The role can only be granted here (server credentials), never from the app. The account should not
belong to a company: a super admin sees companies only as numbers and account state. Sign out and in
again (or wait for the token refresh) to pick up the new role.
"""

import sys

from firebase_admin import auth

from app.core.config import get_settings
from app.core.firebase import ensure_firebase_app


def main() -> None:
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    email = sys.argv[1]
    ensure_firebase_app(get_settings().firebase_project_id)
    user = auth.get_user_by_email(email)
    claims = dict(user.custom_claims or {})
    if "--revoke" in sys.argv:
        claims.pop("role", None)
        auth.set_custom_user_claims(user.uid, claims or None)
        print(f"{email}: super admin role removed")
        return
    if claims.get("org"):
        sys.exit(f"{email} belongs to a company; use a separate account for platform administration")
    auth.set_custom_user_claims(user.uid, {"role": "super_admin"})
    print(f"{email}: super admin role granted (sign in again to use it)")


if __name__ == "__main__":
    main()
