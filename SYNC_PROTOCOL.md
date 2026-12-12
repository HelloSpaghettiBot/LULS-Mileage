# Sync protocol v1

Only the mileage owner can sync. A manager can use report endpoints only.
All resources carry stable UUIDs and a server revision. Push operation UUIDs
identify immutable attempts, scoped to the owner. The server locks the owner row,
checks base revisions, writes the resource/change and operation result in the
same transaction, and acknowledges only committed operations.

Replaying the exact operation returns the original result without a second trip,
change or expense. Reusing an operation UUID with different content returns 409.
A stale revision produces a persisted `conflict` result containing the current
server record/revision. A stale/automatic classification cannot overwrite an
explicit user classification. Resolving a conflict creates a new operation UUID.
Never edit and resend the body of an attempted request.

The browser coalesces only unsent edits. After marking an attempt sent durably,
subsequent edits create a later queued operation. Lost responses retry the frozen
operation. Conflicts block only that resource; the user chooses local or server.
Pull pages commit changes and cursor atomically, and do not overwrite pending
local modifications. Retry runs on launch, focus, reconnection and periodic checks;
Background Sync is not required. Session expiration leaves local edits intact.

Android retains a frozen in-flight body independently of the mutable local outbox.
Acknowledgment advances the revision, removes only the matching operation, and
rebases a newer local draft. Pull preserves pending local edits. Vehicle upload
precedes trips; route uploads are bounded to 1,000 observations per batch and use
stable observation UUIDs. Retrying an identical route batch is idempotent; reusing
a point identity for different content or another trip is rejected.

Pull uses an owner-bound HMAC-authenticated opaque cursor. Changes are ordered by
a database sequence. Cross-account/malformed cursors are rejected. Tombstones
remain changes, not hard deletions. This preview does not prune tombstones or
operation logs: retention is indefinite until account deletion. Cursor expiry,
compaction and client-reset protocol must be designed before pruning history.

Opt-in Android connection lets the user upload existing history or only drives
after connection. Original local recording does not depend on authentication.
Disconnecting locally clears the encrypted token, not independent history.
Server revocation invalidates device access. Sync is currently user-triggered on
Android; deferred WorkManager sync/retry scheduling remains planned.

Merges/splits are transactional and idempotent, tombstone parents and create child
UUIDs with lineage. Merge requires adjacent non-overlapping trips within an hour,
with matching vehicle and rate. No distance bridges are added. Proportional split
conserves measured/estimated/corrected distances and expense minor units but is
explicitly marked estimated. Exact raw-route split is not implemented. Existing
report snapshots do not change when their underlying trips are edited.

Not yet implemented: primary-recorder switching, overlap suggestions, route
compression, conflict resolution for all Android setting entities, periodic native
sync and full client reinstallation/restore coverage. Do not describe these as done.
