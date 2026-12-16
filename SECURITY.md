# Security

The app has no authentication service or backend. Android uses private SQLite,
disables system data backup, requires explicit location permissions for GPS and
uses HTTPS for external map requests. WebView serves bundled map assets through
an appassets origin and permits only the visible OpenStreetMap tile host.
The browser uses IndexedDB, HTTPS static hosting, a scoped service worker and
Content-Security-Policy allowing only the two map providers for network requests.

Local records/exports are not end-to-end encrypted. Device locks and private
storage are the user's controls. Keep JSON backups private. Business PDFs exclude
personal drives, notes and raw coordinates. Do not commit credentials, keys,
server files, live data or private screenshots. Debug APKs use the retained
pilot signing certificate and are not Play Store production releases.
