---
name: AI WebView sign-in boundary
description: Distinguish fixable in-app popup/cookie issues from provider-blocked Google Identity Services sign-in.
---

Keep supported web authentication popups inside PW and preserve their opener/callback context and shared cookie behavior. Google Identity Services does not support sign-in inside Android WebViews, so popup and cookie parity cannot guarantee that Google login will complete. Do not spoof browser identity or transfer credentials/cookies to bypass that restriction.

**Why:** Google's official Sign in with Google guidance says Android WebViews are not supported for user sign-in; the user asked that AI-tab login behavior use PW's in-app WebView.

**How to apply:** Fix ordinary WebView popup, third-party-cookie, and redirect handling without claiming that this overrides provider policy. Explain the limitation plainly if Google GIS remains blocked.