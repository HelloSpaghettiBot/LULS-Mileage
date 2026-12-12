# Security

Threats include stolen/shared devices, cross-account browser caches, unauthorized
managers, malicious imports, location leakage, stale/offline edits, stolen sessions
and compromised backups. The implemented boundaries are API ownership checks,
owner/manager roles, owner-bound invitations, revocable sessions/devices,
Argon2id passwords, CSRF/Origin checks, bounded request bodies and restrictive
production configuration. Tests cover concrete authorization and replay cases;
this is not a complete security audit.

Browser cookies are HttpOnly, SameSite=Strict and Secure by default. Production
startup refuses SQLite, insecure cookies and HTTP web origins. For Safari use a
same-origin API proxy; CORS alone is not sufficient for cross-site cookies.
CSRF tokens are required for cookie-authenticated mutations. Native bearer tokens
are issued only after the owner authenticates and pairs a device. Logout rotates
or revokes the relevant session; device revocation removes its sessions. Passwords
and production signing keys never belong in source or logs.

Self-registration requires a private bootstrap token and only one owner can exist.
The owner creates a random, hashed, single-use, one-day manager invitation. There
is only one linked manager. Deleting the owner revokes the linked manager too.
No endpoint enables remote GPS recording. Manager report review cannot mutate the
submitted snapshot or access a trip/route endpoint.

Auth routes have bounded in-process throttling. Before public operation, validate
reverse-proxy client identity, implement durable/shared limits if running more
than one API process, test login/reset abuse and recoverability, and finalize the
email/password reset process. Self-service reset/email verification are not
implemented. This private preview must not be exposed publicly as a finished service.

The UI renders untrusted labels as text. CSV fields are quoted and formula prefixes
are escaped. XLSX exports preserve text cells. Imports use size/count/type limits
and a confirmation preview. No authenticated API response enters the service-worker
cache. On logout, cached account data is cleared, with explicit unsynced-edit warning.

Local raw GPS databases are not independently encrypted yet. Android Keystore
protects the sync token; OS storage protection is not claimed as application-level
database encryption. JSON/CSV exports are plaintext. Use the encrypted backup
scripts only after installing age and keeping its private identity outside source.
No crash-report provider or external telemetry receives location/history.

Pin dependencies, retain lockfiles and run dependency audits on the build VPS.
Container image digests, least-privilege production database grants, backup restore,
retention, operational alerting and a third-party security review remain launch
gates. Never set proxy trust globally on a public listener; explicitly trust only
the installed reverse proxy path if enabling forwarded headers.

Vulnerability contact: OWNER MUST SUPPLY BEFORE PUBLIC LAUNCH. Report issues
privately with sanitized reproduction steps; exclude real route data and credentials.
