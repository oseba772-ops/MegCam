# Security Specification — MegCam Cloud Remote Control

## 1. Data Invariants
1. Every remote room document lives at `/remoteRooms/{roomId}` where `roomId` strictly matches `^[0-9]{6}$`.
2. Zero PII (no emails, phone numbers, or addresses) is stored in `remoteRooms` or `headlines`.
3. Every write operation requires a signed-in user with `request.auth.token.email_verified == true`.
4. `ownerId`, `roomId`, and `createdAt` are strictly immutable after room creation.
5. `list` on `/remoteRooms` is restricted strictly to `resource.data.ownerId == request.auth.uid` so no user can scrape or enumerate active 6-digit room codes.
6. Every assistant mutation goes through action-based `affectedKeys().hasOnly(...)` branches AND `isValidRemoteRoom(incoming())`, enforcing strict types, enums, string length limits, integer bounds, and `updatedAt == request.time`.
7. Once a room's `isLive` is set to `false` by the owner, remote assistant updates are rejected (terminal/closed state locking) until the owner reopens it.
8. Headlines in `/remoteRooms/{roomId}/headlines/{headlineId}` verify parent existence (`exists()`/`get()`) and `parent.data.isLive == true` (Master Gate), enforcing size limits and `createdBy == request.auth.uid`.

## 2. The "Dirty Dozen" Payloads (Expected: PERMISSION_DENIED)
1. **Unauthenticated read/write**: `GET /remoteRooms/482910` with `auth = null`.
2. **Unverified email write**: `UPDATE /remoteRooms/482910` with `auth.token.email_verified = false`.
3. **Room enumeration scrape**: `LIST /remoteRooms` as a non-owner user.
4. **Shadow field injection**: `CREATE /remoteRooms/482910` including extra key `"isAdmin": true`.
5. **Owner spoofing**: `CREATE /remoteRooms/482910` with `ownerId: "someone_else"` instead of `request.auth.uid`.
6. **ID poisoning**: `GET /remoteRooms/bad-id-with-1000-chars...`.
7. **Immutable field overwrite**: Assistant `UPDATE /remoteRooms/482910` changing `ownerId` or `createdAt`.
8. **Value poisoning (1MB headline)**: `UPDATE` with `headline` length > 160 chars.
9. **Client timestamp forgery**: `UPDATE` with `updatedAt` != `request.time`.
10. **Closed room mutation**: Assistant `UPDATE` on a room where `isLive == false`.
11. **Orphan headline creation**: `CREATE /remoteRooms/999999/headlines/h1` when room `999999` does not exist.
12. **Non-owner room deletion**: Assistant `DELETE /remoteRooms/482910` where `existing().ownerId != request.auth.uid`.
