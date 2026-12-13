import re
from datetime import datetime
from decimal import Decimal
from typing import Literal, Annotated
from uuid import UUID
from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator
from zoneinfo import ZoneInfo

Distance = Annotated[Decimal, Field(ge=0, le=100_000_000, max_digits=16, decimal_places=6)]
Rate = Annotated[Decimal, Field(ge=0, le=100, max_digits=8, decimal_places=4)]

class Strict(BaseModel):
    model_config = ConfigDict(extra='forbid', allow_inf_nan=False)

class Credentials(Strict):
    email: str = Field(min_length=3, max_length=254)
    password: str = Field(min_length=12, max_length=256)
    device_id: UUID | None = None
    @field_validator('email')
    @classmethod
    def email_valid(cls, v):
        v = v.strip().casefold()
        if any(c.isspace() for c in v) or ('@' not in v and not re.fullmatch(r'[a-z0-9][a-z0-9_.-]{2,63}', v)): raise ValueError('Enter a username or email address')
        return v

class LoginCredentials(Credentials):
    password: str = Field(min_length=1, max_length=256)

class MapPlace(Strict):
    label: str = Field(min_length=1, max_length=500)
    lat: float = Field(ge=-90, le=90)
    lon: float = Field(ge=-180, le=180)

class MapReverse(Strict):
    lat: float = Field(ge=-90, le=90)
    lon: float = Field(ge=-180, le=180)

class MapSearch(Strict):
    query: str = Field(min_length=3, max_length=200)

class MapRouteRequest(Strict):
    origin: MapPlace
    destination: MapPlace
    round_trip: bool = False

class PlannedRoute(MapRouteRequest):
    provider: Literal['OSRM / FOSSGIS'] = 'OSRM / FOSSGIS'
    outbound_m: Distance
    return_m: Distance
    duration_s: int = Field(ge=0, le=63_072_000)
    geometry: list[tuple[float, float]] = Field(min_length=2, max_length=4000)
    calculated_at: datetime
    @model_validator(mode='after')
    def valid_route(self):
        if self.calculated_at.tzinfo is None: raise ValueError('Route calculation timezone required')
        if self.outbound_m + self.return_m > 100_000_000: raise ValueError('Route exceeds distance limit')
        if not self.round_trip and self.return_m != 0: raise ValueError('One-way route cannot include return mileage')
        if any(not -180 <= lon <= 180 or not -90 <= lat <= 90 for lon, lat in self.geometry): raise ValueError('Invalid route coordinates')
        return self

class Trip(Strict):
    id: UUID
    source: Literal['automatic_android', 'manual_android_gps', 'manual', 'foreground_web', 'import', 'estimated']
    planned_route: PlannedRoute | None = None
    source_device: str | None = Field(default=None, max_length=100)
    started_at: datetime
    ended_at: datetime
    timezone: str = 'UTC'
    origin: str = Field(default='', max_length=500)
    destination: str = Field(default='', max_length=500)
    measured_m: Distance = Decimal(0)
    estimated_m: Distance = Decimal(0)
    corrected_m: Distance | None = None
    classification: Literal['business', 'personal', 'unclassified'] = 'unclassified'
    provenance: str = Field(default='user', max_length=100)
    purpose: str = Field(default='', max_length=200)
    notes: str = Field(default='', max_length=5000)
    category: str = Field(default='', max_length=100)
    employer: str = Field(default='', max_length=160)
    customer: str = Field(default='', max_length=160)
    vehicle_id: UUID | None = None
    rate: Rate = Decimal(0)
    parking_minor: int = Field(default=0, ge=0, le=100_000_000)
    tolls_minor: int = Field(default=0, ge=0, le=100_000_000)
    gap_count: int = Field(default=0, ge=0)
    short_review: bool = False
    deleted: bool = False
    lineage: list[UUID] = Field(default_factory=list, max_length=100)
    split_estimated: bool = False
    version: int = Field(default=1, ge=1)
    server_revision: int = Field(default=0, ge=0)
    @model_validator(mode='after')
    def valid_times(self):
        if self.started_at.tzinfo is None or self.ended_at.tzinfo is None: raise ValueError('UTC offsets required')
        if self.ended_at < self.started_at: raise ValueError('End precedes start')
        try: ZoneInfo(self.timezone)
        except Exception: raise ValueError('Unknown timezone')
        return self

class Vehicle(Strict):
    id: UUID
    name: str = Field(min_length=1, max_length=100)
    details: str = Field(default='', max_length=300)
    archived: bool = False
    deleted: bool = False

class Location(Strict):
    id: UUID
    name: str = Field(min_length=1, max_length=160)
    lat: float = Field(ge=-90, le=90)
    lon: float = Field(ge=-180, le=180)
    radius_m: int = Field(default=150, ge=20, le=5000)
    deleted: bool = False

class Schedule(Strict):
    id: UUID
    name: str = Field(min_length=1, max_length=160)
    timezone: str = 'UTC'
    days: list[int] = Field(max_length=7)
    start: str = Field(pattern=r'^([01]\d|2[0-3]):[0-5]\d$')
    end: str = Field(pattern=r'^([01]\d|2[0-3]):[0-5]\d$')
    classification: Literal['business', 'personal'] = 'business'
    enabled: bool = False
    deleted: bool = False
    @model_validator(mode='after')
    def valid(self):
        try: ZoneInfo(self.timezone)
        except Exception: raise ValueError('Unknown timezone')
        if any(d < 0 or d > 6 for d in self.days): raise ValueError('Days use Monday=0 through Sunday=6')
        return self

class Rule(Strict):
    id: UUID
    name: str = Field(min_length=1, max_length=160)
    origin: str = Field(default='', max_length=500)
    destination: str = Field(default='', max_length=500)
    classification: Literal['business', 'personal']
    priority: int = Field(default=100, ge=0, le=10000)
    enabled: bool = False
    deleted: bool = False

KINDS = {'trip': Trip, 'vehicle': Vehicle, 'location': Location, 'schedule': Schedule, 'rule': Rule}

class PushOperation(Strict):
    operation_id: UUID
    kind: Literal['trip', 'vehicle', 'location', 'schedule', 'rule']
    id: UUID
    base_revision: int = Field(ge=0)
    payload: dict
    @model_validator(mode='after')
    def payload_valid(self):
        obj = KINDS[self.kind].model_validate(self.payload)
        if obj.id != self.id: raise ValueError('Resource ID mismatch')
        self.payload = obj.model_dump(mode='json', exclude_none=True)
        return self

class Push(Strict):
    operations: list[PushOperation] = Field(min_length=1, max_length=100)

class ReportCreate(Strict):
    title: str = Field(min_length=1, max_length=160)
    trip_ids: list[UUID] = Field(min_length=1, max_length=5000)

class Review(Strict):
    decision: Literal['approved', 'rejected']
    note: str = Field(default='', max_length=2000)

class Point(Strict):
    id: UUID
    utcMs: int
    elapsedMs: int = Field(ge=0)
    lat: float = Field(ge=-90, le=90)
    lon: float = Field(ge=-180, le=180)
    accuracy: float = Field(ge=0, le=100000)
    speed: float | None = Field(default=None, ge=0, le=1000)
    bearing: float | None = None
    altitude: float | None = None
    flags: list[str] = Field(default_factory=list, max_length=20)
    accepted: bool = True

class RouteBatch(Strict):
    points: list[Point] = Field(max_length=1000)
