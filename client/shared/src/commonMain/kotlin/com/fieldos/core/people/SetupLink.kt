package com.fieldos.core.people

/** The token of a set-password link (`/sifre/{token}`) the web app was opened with; null elsewhere. */
expect fun passwordSetupToken(): String?

/** Leaves the set-password address (back to `/`) without reloading the page. */
expect fun leavePasswordSetup()
