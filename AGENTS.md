# LULS Mileage development

Source lives on mounted SURFACE_DATA, never FILES. Builds and all automated
checks run only on the owner's 403 VPS, SSH alias `eo-vps`, in
`/home/PwrUser/luls-mileage-dev`. Do not revive the retired EO project.
Keep work sequential. Use one CPU core and at most 2500 MiB for project builds.
Use `systemd-run --user --scope -p CPUQuota=100% -p MemoryMax=2500M`.
Never modify existing services, production databases, DNS or firewalls.
Do not deploy or publish without authorization. Android and browser only.
Keep IMPLEMENTATION_STATUS.md and TESTING.md honest about unverified behavior.
The full product is for one mileage user and one linked manager. Managers receive synced business-drive details automatically, plus explicitly
submitted report snapshots. Never expose personal drives, private notes, raw
routes or recording-device control. Do not expand into a fleet.

Owner-authorized live pilot exception, December 12: Mileage-only nginx includes
and the new `luls-mileage-db` / `luls-mileage-api` services are installed. Preserve
all unrelated routes/services. The owner requested public GitHub source and an APK
release. Never commit the separately supplied live account usernames/passwords,
server.env, live database, token vault, recovery keys or live-account screenshots.

Owner update, December 12 (map release): stop VPS automated tests and publish after
building; the owner will test the APK. Do not start further test suites without a
new owner request. Keep Android/web builds on 403 with the same resource limits.

Owner update, December 12: business drives must appear in the company dashboard
when synced, without a report-submission step. Android must have a visible OSM
map, GPS-derived departure/destination with editable names, simple miles/date/time
controls and professional navigation. The owner explicitly approved automatic Photon/komoot GPS start/end address lookup
in chat. Enable it by default after signing in to the configured live pilot server,
without asking again; preserve a Settings opt-out. Other servers still require
the explicit in-app provider-sharing opt-in. Send endpoints only, never full routes
or private notes.
