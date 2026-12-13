# Maps and road-mileage estimates

Android and the user dashboard offer **Calculate road mileage**. Search for a
starting point and destination, select the intended results, and calculate a
one-way or round-trip driving route. Round trips request a separate return route;
the total is the outbound distance plus that return distance, not twice the
outbound distance. Driving time excludes stops and traffic predictions.

Saving is explicit. An estimated drive uses `source=estimated`, `measured_m=0`
and `estimated_m` from the routing result. The original measured mileage of an
existing GPS drive is not overwritten. Estimated geometry is stored in the trip's
`planned_route`, separate from GPS observations. A round trip is one log entry;
its destination names the visited place, and its saved metadata and exports identify
that it includes the return leg. Date/time, classification, purpose and vehicle
can be chosen before saving. Split/merge descendants omit the whole original
planned geometry, so they never display it as a route measured for the child.

Open drive details and choose **Show route map** to view a saved route. Recorded
GPS gaps and recovered anchors remain separate line segments. Manual drives
without GPS or a saved plan have no map; create a route estimate instead.

## Providers and privacy

- Search: [Photon / komoot](https://github.com/komoot/photon), using OSM data. The
  demo permits occasional searches only; this pilot is for one mileage user.
- Driving directions: [OSRM / FOSSGIS](https://routing.openstreetmap.de/about.html).
  Maximum one request per second, no bulk use, identified application requests.
- Tiles: [OpenStreetMap](https://operations.osmfoundation.org/policies/tiles/).
  Visible attribution, ordinary HTTP caching, no prefetch, no offline tile download.
- Map renderer: bundled [Leaflet 1.9.4](https://github.com/Leaflet/Leaflet/tree/v1.9.4),
  BSD-2-Clause; the license is included alongside both copies of the assets.

Search/calculate are explicit user actions. The form explains that entered search
text goes to Photon and the chosen endpoint coordinates go to FOSSGIS, whose
servers may log requests. The calculator never reads the user's saved drives or
GPS. Opening a map loads visible-area tiles; the tile server can infer that area.
Only the mileage owner can call the backend map endpoints. Company accounts cannot search, calculate or obtain geometry. Their current
Business drives view and submitted reports contain business endpoints, mileage,
source and round-trip flags, without private notes or route coordinates.

The backend serializes provider calls, allowing at least 1.1 seconds between them,
with a bounded 15-minute owner-scoped memory cache (128 entries). No search query
is written to the project database. These free community services have no uptime
guarantee. Search, new road calculations and uncached tiles require internet;
manual entries and saved mileage remain usable offline. An unavailable/no-route
response never falls back to invented straight-line mileage.

Operators can set fixed HTTPS `MAP_SEARCH_URL` (Photon API) and `MAP_ROUTE_URL`
(OSRM driving route endpoint) on the private server environment, then restart only
the Mileage API. Switch to a suitable hosted or self-hosted service before wider
use. A provider change needs no Android update. Tile URLs are currently bundled;
changing the tile provider requires a client/static-assets update.

## Verification

Provider failure, permission/CSRF boundaries, cache/rate gates, independent return
legs, geometry bounds, estimated-trip sync, report privacy and split behavior have
regression checks. Browser workflow tests use synthetic places and mocked tiles;
they never crawl community tile servers. See TESTING.md for actual run results.
The native estimate/store/backup/sync check is included in instrumentation source;
its execution is separate from successful APK compilation.

## Android 0.1.3 visible map and place-name fill

Home contains a map card and the bottom navigation has Map. A foreground GPS fix
centers the map; completed routes can be selected and opened in an editor with
miles and native date/time pickers. The route planner prefills current departure.

The live pilot owner explicitly approved automatic Photon/komoot endpoint lookup
in chat. It defaults on after live account sign-in, without a second approval,
and preserves explicit Settings opt-outs. Custom servers require in-app opt-in.
Only the first and last accepted GPS fixes
of completed drives are looked up. Jobs run separately from the GPS recorder;
lookup also happens during sync/review. Empty fields are filled transactionally,
never replacing nonempty manual labels. Two trips per lookup run, five-minute
retry backoff, existing provider rate limits and bounded caching prevent continuous
geocoding. Turning the setting off cancels queued lookup work. Date/time, measured
miles and an unambiguous sole active vehicle are populated locally.
