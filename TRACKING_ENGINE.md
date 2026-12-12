# Native tracking engine

This is an implemented heuristic engine under test, not a validated production
detector. Real-device detection rate, battery drain and mileage error are unknown.
The 98% detection and 1–3% distance-error numbers remain engineering targets.

| State/event | Transition / evidence |
|---|---|
| IDLE → POSSIBLE_DRIVE | Accurate fix and movement around 4.5 m/s (10 mph), with no current walking/cycling evidence |
| POSSIBLE_DRIVE → ACTIVE_DRIVE | Three consecutive credible movement observations, at least 10 s and 80 m displacement; replay bounded start buffer |
| POSSIBLE_DRIVE → IDLE | Confirmation interrupted by lack of credible movement or walking/cycling |
| ACTIVE_DRIVE → TEMPORARY_STOP | At least 30 s of stationary evidence; traffic lights keep the same session |
| TEMPORARY_STOP → ACTIVE_DRIVE | Credible movement above 1.4 m/s |
| Stop → POSSIBLE_END | 5 minutes stationary |
| Stop → FINALIZE → IDLE | 10 minutes stationary, or 2 minutes plus fresh walking evidence; fresh credible GPS is required |
| Active → DEGRADED | Location missing for more than 60 s, or a provider/permission failure where surfaced; no stationary inference from missing GPS |
| Restart/reboot → RECOVERY | Keep session identity and committed points, discard previous measurement anchor and clock baseline |
| RECOVERY/DEGRADED → ACTIVE_DRIVE | A new credible fix establishes coverage; do not bridge the gap |
| User pause/disable → PAUSED | Stop location requests, store no new points, preserve active history |
| User resume → RECOVERY/IDLE | New measurement anchor; mark an interrupted active interval |
| Manual Start → ACTIVE_DRIVE | Explicit visible user action; manual sessions require Finish |
| User Finish → FINALIZE → IDLE | Keep short drives, including zero/low distance for review |

Intervals use elapsed realtime. UTC describes records; boot count and a cleared
anchor prevent crossing incompatible boot clocks. Duplicate/out-of-order elapsed
readings cannot add distance. Invalid coordinates and accuracy over 50 m are
rejected for calculation, while valid original observations and quality flags are
stored separately. A >75 m/s implied jump is rejected without poisoning the anchor.
Movement inside max(3 m, 0.6 × minimum accuracy) is drift; the spatial anchor is
retained so slow genuine movement can accumulate. The reference geodesic is
haversine on a mean-radius sphere (6,371,008.8 m), not a road routing estimate.

Gaps over 60 s add zero measured distance across the gap. Original point flags
remain available. No route matching, invented tunnel points or manufactured road
distance is included. Short trips under approximately half a mile are retained
and flagged, not deleted. Display geometry never replaces original observations.

Idle requests use balanced power around 30 s. Candidate/active requests use high
accuracy around 5 s, batched for up to two intervals. Timers run around 15 s.
An idle start buffer is bounded to 24 accurate observations / 3 minutes; committed
unassigned observations older than the window are removed. Accepted active points
remain durable. Real phone battery behavior has not been measured.

## Android activation and restrictions

Foreground coarse/precise location and activity permission are requested in
context. Background permission is a separate settings action (separate dialog on
Android 10). Notification permission is separate on Android 13+. The location
foreground service declares location type and the corresponding permission.
The user enables it from a visible activity, with an ongoing status notification.
An activity-transition receiver records evidence only: it never assumes permission
to launch a new location foreground service from the background.

Ordinary service/process recreation retains committed state and begins with a
new anchor, subject to OS permission/start restrictions. A boot receiver records
interruption and asks the user to reopen and re-enable. It does not claim automatic
boot recovery. Force-stop and permission revocation prevent recording. OEM battery
settings are user-directed, never silently bypassed. No WorkManager GPS loop exists.
The notification's Pause action is safe without trip-edit interaction while driving.

Verify lock-screen operation, notification actions, process death, reboot, fallback
location, missing Play services and battery policy on physical devices before
claiming reliability. Relevant official sources were checked December 12, 2026:

- [Location guidance](https://developer.android.com/develop/sensors-and-location/location)
- [Foreground services](https://developer.android.com/develop/background-work/services/fgs)
- [Background service start restrictions](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start)
- [Separate background location permission](https://developer.android.com/develop/sensors-and-location/location/permissions/background)

Finishing a paused session saves its trip while leaving the recorder paused.
Finishing an empty paused recorder also keeps it paused; only an explicit resume,
enable, or new manual GPS start authorizes new location requests.
