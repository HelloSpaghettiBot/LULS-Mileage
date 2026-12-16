# Static deployment

The owner authorized retiring the Mileage backend on December 14–15, 2026,
explicitly without backups. `luls-mileage-api` and `luls-mileage-db` were stopped,
disabled and removed on the 403 VPS, together with `/home/PwrUser/luls-mileage-live`
including its database/private config/runtime. The Mileage-only 403world nginx
include and proxy were removed. Unrelated services/routes were preserved.

`luls.lol/mileage/` hosts only static production PWA files. The former
`/mileage/api/` path returns HTTP 410 and does not proxy to a backend.
`infra/nginx.live-public.conf` supplies static routing and CSP for direct Photon
and OSRM calls. No DNS or firewall changes are required.

Build on 403 under the project CPU/memory scope, verify signature identity, then
publish the APK, static browser files and app listing on the separate LULS web
host. Publish GitHub source/release and itch.io APK. Existing app versions need
upgrading; each updated installation retains its local library. No VPS backup,
server account or synchronization process is part of this release.
