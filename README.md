# ACCS Companion

ACCS Companion combines the VirtualCC Fabric server systems with the ResourcePack client marker protocol for Minecraft Java 1.21.1 and Java 21. The Fabric mod is shared by the client and backend; the existing Paper hub and Velocity proxy plugins remain separate platform components.

## Current Companion changes

- The Fabric server sends authoritative balance snapshots and balance changes over server-to-client custom payloads. It does not register a client-to-server balance payload or accept balance edits from the client.
- The client renders the balance HUD from local state and locally configured glyph mappings. The server no longer renders currency action-bar messages.
- The server sends the effective keep-inventory status. The client renders a status badge with an on/off icon.
- Existing VirtualCC config/database paths and economy features are retained.

The integrated resource-pack marker client reads only `accs.resourcepack.version`. The full mod-level pack loader and pack update delivery are still to be implemented. Paper and Velocity enforcement remains in `../accs-resourcepack` pending migration/renaming of those platform components. No Companion build or live server test has been run for these changes.

See [PROJECT_HANDOFF.md](PROJECT_HANDOFF.md) for the original VirtualCC behavior and persistence details. That handoff predates Companion and should be treated as historical for HUD rendering and mod identity.
