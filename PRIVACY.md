# Privacy

LULS Mileage 0.2.0 stores drives locally in Android private SQLite or browser
IndexedDB. No account, login, advertising, telemetry, cloud sync or company sharing.
PDFs are generated on-device; the user chooses where to save/share them.
Business reports exclude personal/deleted drives, private notes and raw coordinates.
Full JSON backups contain local personal history/routes and must be protected.

Maps load visible-area tiles from OpenStreetMap. Place search sends entered text
to Photon/komoot. Road calculations send selected endpoints to OSRM/FOSSGIS.
Automatic Android GPS address lookup sends start/end points to Photon; the owner
authorized it by default and Settings preserves explicit opt-outs. Providers may
log IP addresses, searches and locations. No full recorded route or private note
is sent to these providers. Public map services do not guarantee availability.

Each browser profile and Android installation has separate local history. Removing
app/browser data removes that local copy. Earlier cached browser account data is
migrated once into the local library; the retired VPS database was removed without
a backup at the owner's explicit request.
