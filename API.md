# API v1

FastAPI publishes `/openapi.json` and `/docs`; the checked-in
`contracts/openapi.json` is generated from the application. Use the schema for
exact fields and validation. All application paths are prefixed `/api/v1`.

| Endpoint | Permission and behavior |
|---|---|
| GET /health, /ready | Minimal process/database health, no personal data |
| GET /rates | Verified official US tax reference rows, category/effective date filter; independent of employer rates |
| POST /auth/register | Private bootstrap token; exactly one owner |
| POST /auth/login | Password; browser session cookie or explicitly paired device token |
| POST /auth/logout, /auth/refresh | Authenticated session; cookie mutations require CSRF |
| POST /auth/accept-invite | Hashed single-use manager invitation; one-day expiry |
| GET /me | Current role and CSRF token |
| GET /me/export | Owner's complete server records; manager receives only visible reports |
| DELETE /me | Delete account and owned server data; independent Android history retained |
| POST /manager/invitation | Owner only; exactly one manager bound to that owner |
| DELETE /manager | Owner only; revoke manager/invitations without deleting business reports |
| POST /sync/push | Owner only; up to 100 validated idempotent operations |
| GET /sync/pull | Owner only; opaque owner-bound cursor, 1–500 change page |
| GET /records/{kind} | Owner only; trip/vehicle/location/schedule/rule; offset/limit pagination |
| GET, POST /trips/{id}/route | Owner only; bounded raw-point batches and stable IDs |
| POST /trips/merge | Owner only; revisions, idempotency, adjacency and conservation |
| POST /trips/{id}/split | Owner only; revision plus fraction; explicitly estimated |
| GET /devices; POST /devices/{id}/revoke | Owner only; revoke device sessions |
| POST /reports | Owner only; selected active business-trip snapshot |
| GET /reports | Owner's reports, or linked manager's submitted reports only |
| POST /reports/{id}/submit | Owner explicitly publishes a draft to their manager |
| POST /reports/{id}/review | Linked manager only; approve/reject submitted snapshot |
| GET /reports/{id}/download | Visible snapshot, format csv/json/pdf/xlsx |

Cookie sessions require `X-CSRF-Token` for mutations. Browser requests use
credentials and an allowed frontend Origin. Native device requests use
`Authorization: Bearer …`; manager login cannot create a recorder token.
Errors use standard FastAPI `detail` fields; authentication failures do not expose
whether an email exists. Request bodies are limited to 2 MiB. No GPS data belongs
in server access logs.

Push example (synthetic values):

```json
{"operations":[{"operation_id":"c70772d1-f39b-4b4c-a14f-8a702097e713","kind":"vehicle","id":"1e0121ce-dcd9-4e59-83ba-b2da6cbfa574","base_revision":0,"payload":{"id":"1e0121ce-dcd9-4e59-83ba-b2da6cbfa574","name":"Test vehicle","details":"Synthetic fixture","archived":false,"deleted":false}}]}
```

No public password reset, email verification, primary-recorder switching,
organization/accounting integration, exact route split, GPX import or per-trip
permanent-delete endpoint is implemented yet. Avoid implying endpoint coverage
from the illustrative product brief alone.
