# Reference workflows and parity

Independent implementation based on public workflow documentation reviewed on
December 12, 2026. No proprietary code, artwork, wording, algorithms or private
APIs are used. This table does not claim a finished MileIQ replacement.

References:

- [MileIQ overview](https://mileiq.com/)
- [Documented capabilities](https://support.mileiq.com/hc/en-us/articles/218138823-What-can-I-do-with-MileIQ)
- [Work hours and shifts](https://support.mileiq.com/hc/en-us/articles/203798899-How-to-set-Work-Hours-and-Work-Shifts)
- [Joining drives](https://support.mileiq.com/hc/en-us/articles/204473575-How-to-join-Drives)
- [Classification workflows](https://support.mileiq.com/hc/en-us/articles/203798909-Drive-classification-best-practices)

| Reference feature | Our implementation / difference | Verification/status |
|---|---|---|
| Automatic drive detection | Native persistent Kotlin engine, fused/platform location, activity evidence | Core replay/unit checks; physical devices blocked |
| Screen-locked recording | User-enabled Android location foreground service | Implemented; device testing blocked |
| Browser access | Responsive React/TypeScript app; optional PWA | Build/type check, 13 storage/domain tests and Chromium E2E passed |
| iPhone recording | Manual browser records; background tracking explicitly unsupported | Intentional platform limit |
| Foreground browser GPS | Optional future workflow | Planned, no recording button presented |
| Local recording without account | Android SQLite owns recording and state | Implemented; native persistence instrumentation pending |
| Offline web edits | Account-specific IndexedDB/outbox, shell-only service-worker cache | Automated storage and offline reload E2E passed |
| Business/personal swipe | Browser gestures and accessible buttons; native buttons | Implemented; native swipe gesture planned |
| Undo | Classification undo on both clients | Implemented; browser E2E passed |
| Edit mileage/purpose/notes | Original measured and corrected values separated | API validations; client UI implemented |
| Search/filter/bulk review | Browser date/vehicle/source/class/search and selection; native simpler filters | Browser implemented; complete Android parity planned |
| Join adjacent drives | Account-connected browser and transactional API; ≤1 hour, same vehicle/rate | API conservation/idempotency tested |
| Split drive | Proportional split with estimated labels and lineage | API conservation tested; exact route split planned |
| Vehicles | Add/edit/archive browser; add/archive native, retained history | Implemented; odometer/Bluetooth/rate overrides planned |
| Work hours | Browser weekday/time/timezone/overnight schedules with explicit preview | Overnight function tested; exceptions/breaks/native UI planned |
| Frequent routes | Explicit endpoint-label rules, deterministic priorities and previews | Implemented; learned suggestions/proximity planned |
| Named places | Browser manual name/coordinates/radius | Implemented; geofencing, geocoding and native UI planned |
| Reports | Actual business-trip snapshots, four API export formats | API tests passed |
| Offline Android reports | Date-filtered business CSV/PDF and complete JSON backup | Implemented; native offline XLSX planned |
| Employer reimbursement | Saved custom rates; exact per-trip monetary rounding | Golden checks Kotlin/Python/TypeScript |
| Official tax rate tables | Source-verified effective-date table and API implemented; client selection planned | No automatic tax-eligibility claim |
| Account/device sync | Optional owner login, revisions, idempotency, tombstones, conflicts | API/outbox tests; native HTTPS/device round trip pending |
| Manager review | Exactly one invited manager; explicitly submitted business snapshots | API authorization and browser E2E passed |
| Privacy controls | Consent, pause, token encryption, server export/delete and cache separation | API/storage tests; full local delete/restore planned |
| Route maps | Native local route line, no external provider | Native UI implemented; browser maps/provider selection planned |
| Team/fleet/billing | Excluded from this two-account scope | Intentionally excluded |
| Native iOS | Excluded | Browser management only |
| Subscription/trip caps/ads | None | Intentional difference |

Production acceptance additionally needs physical Android reliability/battery/
accuracy, real iPhone testing, signing, operational owner-key restore, privacy/terms
contact completion and the remaining feature work in IMPLEMENTATION_STATUS.md.
