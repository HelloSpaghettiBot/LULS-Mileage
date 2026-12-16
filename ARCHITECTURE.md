# Local architecture

Android: Compose UI → private SQLite Store, with native foreground GPS recording
and a Kotlin tracking engine. No account or synchronization jobs. Existing SQLite
schema is retained for compatible upgrades; obsolete outbox metadata is cleared.
Business PDF reports use Android PdfDocument with decimal reimbursement calculations.

Browser: React/TypeScript → IndexedDB through Dexie. Static PWA assets are served
by nginx. No application server, account endpoint, session cookie or API proxy.
Previously cached account records are copied once into the local library without
contacting a server. Web reports use jsPDF entirely in the browser.

Maps: bundled Leaflet renders visible OpenStreetMap tiles. Native HttpURLConnection
and browser fetch call Photon and OSRM directly. Calls are serialized with at least
1.1 seconds between requests and bounded 15-minute caching. Reverse address lookup
uses only GPS endpoints; full routes/private notes are not sent. Failure never
substitutes invented distance. Round trips request the return leg separately.

Every trip snapshots its own employer rate. Decimal arithmetic rounds each trip's
mileage reimbursement to cents, then adds parking/tolls. PDFs show itemized rows
and report totals. Personal/deleted entries, notes and coordinates are excluded.
