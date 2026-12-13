"""User-triggered OSM place lookup and car routing; never reads saved trips/GPS.

Public community services support occasional pilot use only. One serialized
request per 1.1 seconds across both providers; bounded, short-lived memory cache.
Provider URLs are operator-configurable without an Android update.
"""
from collections import OrderedDict
from datetime import datetime, timezone
from decimal import Decimal, ROUND_HALF_UP
import json
import math
import threading
import time
from urllib.parse import urlencode, urlsplit
from urllib.request import Request, urlopen
from fastapi import HTTPException
from . import schemas as S

class MapProvider:
    def __init__(self, search_url, route_url):
        for url in (search_url, route_url):
            parsed = urlsplit(url)
            if parsed.scheme != 'https' or not parsed.hostname or parsed.username or parsed.query or parsed.fragment:
                raise RuntimeError('Map provider endpoints must be fixed HTTPS URLs')
        self.search_url = search_url.rstrip('/') + '/'
        self.route_url = route_url.rstrip('/')
        self.lock = threading.Lock()
        self.next_request = 0.0
        self.clock = time.monotonic
        self.sleep = time.sleep
        self.cache = OrderedDict()

    def _fetch(self, url):
        request = Request(url, headers={'User-Agent': 'LULS-Mileage/0.1.3 (+https://luls.lol/mileage/)', 'Accept': 'application/json'})
        with urlopen(request, timeout=18) as response:
            body = response.read(4_194_305)
            if len(body) > 4_194_304: raise ValueError('Provider response too large')
            return json.loads(body)

    def _request(self, key, url):
        # Nonblocking admission avoids unbounded queues when a client repeats clicks.
        if not self.lock.acquire(blocking=False):
            raise HTTPException(429, 'Another map request is running. Try again in a moment.')
        try:
            now = self.clock()
            if key in self.cache:
                expiry, value = self.cache.pop(key)
                if expiry > now:
                    self.cache[key] = (expiry, value)
                    return value
            self.sleep(max(0, self.next_request - now))
            try:
                value = self._fetch(url)
            except Exception:
                # Never echo provider URLs, place searches or returned internals.
                raise HTTPException(503, 'Map service unavailable. Try again later or enter mileage manually.') from None
            finally:
                self.next_request = self.clock() + 1.1
            self.cache[key] = (self.clock() + 900, value)
            while len(self.cache) > 128: self.cache.popitem(last=False)
            return value
        finally:
            self.lock.release()

    def search(self, owner_id, query):
        query = ' '.join(query.split())
        if len(query) < 3: raise HTTPException(422, 'Enter at least three characters, including a city or postcode.')
        data = self._request((owner_id, 'search', query.casefold()), self.search_url + '?' + urlencode({'q':query, 'limit':5, 'lang':'en'}))
        return {'places':self._places(data), 'attribution':'Search: Photon / komoot. Data © OpenStreetMap contributors.'}

    @staticmethod
    def _places(data):
        places = []
        try:
            for feature in data.get('features', [])[:5]:
                lon, lat = feature['geometry']['coordinates'][:2]
                props = feature['properties']
                street = ' '.join(str(props.get(k, '')).strip() for k in ('housenumber', 'street')).strip()
                bits = [props.get('name'), street, props.get('city') or props.get('town') or props.get('village'), props.get('state'), props.get('postcode'), props.get('country')]
                label = ', '.join(dict.fromkeys(str(b).strip() for b in bits if b))[:500]
                if label: places.append(S.MapPlace(label=label, lat=lat, lon=lon).model_dump())
        except (KeyError, TypeError, ValueError):
            raise HTTPException(503, 'Place search returned an invalid response. Try another place.') from None
        return places

    def reverse(self, owner_id, data):
        lat, lon = round(data.lat, 5), round(data.lon, 5)
        endpoint = self.search_url.rstrip('/').removesuffix('/api') + '/reverse'
        reply = self._request((owner_id, 'reverse', lat, lon), endpoint + '?' + urlencode({'lat':lat,'lon':lon,'limit':1,'lang':'en','radius':0.2}))
        places = self._places(reply)
        place = places[0] if places else None
        if place:
            # Retain the observed GPS coordinate, not the nearby POI's center.
            place = {**place, 'lat':data.lat, 'lon':data.lon}
        return {'place':place, 'attribution':'Address: Photon / komoot. Data © OpenStreetMap contributors.'}

    def _leg(self, owner_id, a, b):
        coords = f'{a.lon:.6f},{a.lat:.6f};{b.lon:.6f},{b.lat:.6f}'
        data = self._request((owner_id, 'route', coords), self.route_url + '/' + coords + '?overview=full&geometries=geojson&steps=false')
        try:
            if data.get('code') != 'Ok' or not data.get('routes'): raise ValueError()
            route = data['routes'][0]
            meters = Decimal(str(route['distance'])).quantize(Decimal('0.001'), rounding=ROUND_HALF_UP)
            seconds = float(route['duration'])
            points = route['geometry']['coordinates']
            if not meters.is_finite() or not 0 < meters <= 100_000_000 or not math.isfinite(seconds) or not 0 < seconds <= 31_536_000: raise ValueError()
            if len(points) < 2: raise ValueError()
            # Bound saved geometry; distance always uses the provider's full route.
            stride = max(1, math.ceil((len(points) - 1) / 1999))
            geometry = points[::stride]
            if geometry[-1] != points[-1]: geometry.append(points[-1])
            for point in geometry:
                if len(point) != 2 or not all(math.isfinite(v) for v in point) or not -180 <= point[0] <= 180 or not -90 <= point[1] <= 90: raise ValueError()
            return meters, seconds, geometry
        except (KeyError, TypeError, ValueError, ArithmeticError):
            raise HTTPException(422, 'No driving route found between those places. Try more specific nearby locations.') from None

    def route(self, owner_id, data):
        if abs(data.origin.lat - data.destination.lat) + abs(data.origin.lon - data.destination.lon) < 0.000001:
            raise HTTPException(422, 'Choose different starting and destination locations.')
        outbound, duration, geometry = self._leg(owner_id, data.origin, data.destination)
        returning = Decimal(0)
        if data.round_trip:
            returning, seconds, back = self._leg(owner_id, data.destination, data.origin)
            duration += seconds
            # Keep the join explicit even if the provider snaps each leg differently.
            geometry = geometry + back
        plan = S.PlannedRoute(origin=data.origin, destination=data.destination, round_trip=data.round_trip,
            outbound_m=outbound, return_m=returning, duration_s=round(duration), geometry=geometry,
            calculated_at=datetime.now(timezone.utc))
        return {'distance_m':str(outbound + returning), 'planned_route':plan.model_dump(mode='json'),
                'attribution':'Driving route: OSRM / FOSSGIS. Data © OpenStreetMap contributors.'}
