# LULS Mileage development

Source lives on mounted SURFACE_DATA, never FILES. Builds and automated checks
run only on the owner's 403 VPS (`eo-vps`) in `/home/PwrUser/luls-mileage-dev`.
Keep work sequential in `systemd-run --user --scope -p CPUQuota=100% -p MemoryMax=2500M`.
Do not revive the retired EO project or change unrelated services, DNS or firewalls.

Owner direction December 14–15, 2026: remove the Mileage backend from the VPS,
without backups. Make Android and the browser entirely local, with no accounts,
login, sync or company dashboard. Export business PDF reports with miles, saved
reimbursement rates, parking, tolls and totals. Keep OpenStreetMap functional via
direct public providers. Publish to GitHub, luls.lol and itch.io. The owner requested
functional verification; focused tests are authorized again for this release.

Preserve existing device records and signing identity. Never commit old credentials,
private configuration, tokens, keys, live data or account screenshots. Do not include
personal drives, private notes or raw coordinates in business reports. Endpoint
address lookup was explicitly authorized; preserve Settings opt-outs. No bulk map
requests or tile downloads. Keep IMPLEMENTATION_STATUS.md and TESTING.md honest:
builds/emulators do not establish physical-drive accuracy or battery behavior.
