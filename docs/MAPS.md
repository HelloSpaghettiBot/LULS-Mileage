# Direct maps

Both clients use bundled Leaflet 1.9.4 and visible tiles from
https://tile.openstreetmap.org with attribution and a Fix the map link.
No bulk downloads, prefetch or offline tile archives. Native requests identify
LULS Mileage; browser requests send an origin referrer. Ordinary HTTP tile caching
is respected. See https://operations.osmfoundation.org/policies/tiles/.

Search/reverse: Photon/komoot, https://photon.komoot.io/.
Driving routes: OSRM/FOSSGIS, https://routing.openstreetmap.de/routed-car/route/v1/driving/.
Both are contacted directly without an account or LULS API. Requests are serialized
at least 1.1 seconds apart with bounded 15-minute caching. A round trip requests
the return route independently and adds its distance/time. Geometry is bounded
and stored separately from recorded GPS. Invalid/no-route responses report an
error instead of inventing a straight-line distance.

Search/calculate are explicit actions. Android GPS endpoint lookup defaults on
under the owner's prior approval, preserving explicit opt-outs in Settings.
Only endpoints go to the address service; private notes and complete GPS routes
remain local. Public providers may log requests and do not guarantee uptime.
Uncached tiles/search/new road calculations require internet. Manual labels,
local recording and PDF export work without map access.

Live Photon and OSRM requests returned HTTP 200 and Access-Control-Allow-Origin: *
during December 15 verification. Browser map/provider/round-trip checks and Android
verification results are recorded in TESTING.md, with physical-device limits stated.
