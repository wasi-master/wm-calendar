// Settings for one copy of the web app, read when it starts. Edit this file where the app is
// served (it is a plain file next to index.html); the build leaves both values empty, and with no
// client id the app offers no sign-in for that service.
//
// googleClientId: an OAuth client id from Google Cloud. Google's "Web application" clients need
// a client secret for the code exchange, which a page cannot keep, so use a client type that
// supports PKCE without a secret (a "Desktop" client), or expect Google sign-in to fail here.
// Add <where the app is served>/oauth.html as an authorized redirect URI.
//
// msClientId: an application (client) id from Microsoft Entra, with a "Single-page application"
// platform whose redirect URI is <where the app is served>/oauth.html. That platform uses PKCE
// and needs no secret.
window.WMCAL_CONFIG = {
    googleClientId: '',
    msClientId: '',
};
