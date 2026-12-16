# Verification — 0.2.0, December 15, 2026

Builds and checks ran sequentially on the owner's 403 VPS with CPUQuota=100%
and MemoryMax=2500M. No local builds/tests.

- Android debug APK and instrumentation package compiled successfully. Final
  Android lint completed successfully with no errors. Existing debug package ID
  `lol.luls.mileage.debug` and signing certificate are retained (versionCode 5).
- 19 Kotlin tracking-engine tests passed.
- 11 browser unit tests passed, including decimal miles/reimbursement, storage,
  PDF totals/privacy and multipage output.
- 3 Chromium workflows passed: local entry/edit/persistence, offline PDF and map
  rendering with no private API calls; separate return-leg mileage; unavailable
  providers without invented mileage. Workflow tiles/route data were synthetic.
- Occasional live Photon search and OSRM route probes returned HTTP 200,
  useful places/road mileage and Access-Control-Allow-Origin: *.
- Public browser app returns HTTP 200 with map-provider CSP; retired API returns 410.

Android emulator startup was stopped at the owner's explicit request to publish
immediately. The new native storage/PDF/live-tile instrumentation checks were
compiled but not executed. Physical Android driving, screen-lock behavior,
vendor permissions and battery performance remain unverified for 0.2.0.
No claim of physical-drive or native live-tile validation is made.
