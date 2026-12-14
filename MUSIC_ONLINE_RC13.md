# RC13: Android music-only transport

Endpoint: https://chanti-music-diary.ostrovskaia220896.workers.dev
Private D1 database chanti-music-diary. Existing bridge not modified.
User enters a one-use 256-bit pairing code. Device generates a distinct 256-bit token and retains it in private app preferences; server stores hash only. No secret in source/APK. Only new events after pairing are eligible. Disable stops future sends; already received records stay on server. Old journal remains local.
Live sends serialized on a worker; network-constrained periodic JobScheduler fallback (15 minutes minimum). Stable event/request IDs; server receipts checked against both IDs; pending rows retained on failure. Server acceptance explicitly distinct from delivery into chat. No audio, no video, no Magir data sent.
Reader target: existing ordinary "Музыкальный дневник opener"; scheduled MD-001 delivery reported successful by Tilda, but real music event delivery not yet verified. Reader must access separate D1 through authorized connector; create its automation from that exact chat, not another. No private API or session token.
