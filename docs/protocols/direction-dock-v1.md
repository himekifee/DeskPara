# Direction Dock Protocol v1

Status: frozen binary contract for future direction-dock firmware. This document defines framing and correlation only; the Android BLE client and firmware lifecycle are separate work.

## GATT contract

| Role | UUID | Property |
| --- | --- | --- |
| Service | `8f3a0001-7c2d-4d6b-9f34-6e5a2b1c0001` | service |
| RX | `8f3a0002-7c2d-4d6b-9f34-6e5a2b1c0001` | write-with-response |
| TX | `8f3a0003-7c2d-4d6b-9f34-6e5a2b1c0001` | notify |

The Android write callback reports transport delivery only. It is not ACK and cannot report physical completion.

## Frame

Frames are at most 19 bytes. Multi-byte integer fields are little-endian.

| Offset | Size | Field |
| --- | --- | --- |
| 0 | 2 | magic `DA 7A` |
| 2 | 1 | version `01` |
| 3 | 1 | message type |
| 4 | 1 | flags, opaque u8 preserved by v1 |
| 5 | 2 | sequence, u16LE |
| 7 | 1 | payload length, `0..9` |
| 8 | length | payload |
| 8+length | 2 | CRC, u16LE |

CRC is CRC16/CCITT-FALSE over `version` through the final payload byte: polynomial `0x1021`, initial value `0xFFFF`, no input or output reflection, final XOR `0x0000`. The known answer for ASCII `123456789` is `0x29B1`. Magic and the CRC bytes are outside the CRC input.

## Messages

`u8` and `u16` payload values not otherwise constrained are transported as opaque numeric codes. This contract does not invent mode, sector, status, reason, result, capability-bit, or fault-code registries.

| Direction | Type | Name | Payload | Sequence |
| --- | --- | --- | --- | --- |
| Phone to dock | `01` | HELLO | `clientCaps:u16LE` | nonzero |
| Phone to dock | `02` | PING | empty | nonzero |
| Phone to dock | `10` | MODE | `mode:u8` | nonzero |
| Phone to dock | `20` | TURN | `sector:u8` | nonzero |
| Phone to dock | `21` | HOME | empty | nonzero |
| Phone to dock | `22` | CLEAR_FAULT | empty | nonzero |
| Phone to dock | `7F` | STOP | empty | nonzero |
| Dock to phone | `81` | CAPABILITIES | `caps:u16LE` | matching HELLO sequence |
| Dock to phone | `82` | ACK | `commandType:u8,status:u8` | matching command sequence |
| Dock to phone | `83` | NACK | `commandType:u8,reason:u8` | matching command sequence |
| Dock to phone | `84` | COMPLETED | `commandType:u8,result:u8` | matching command sequence |
| Dock to phone | `90` | DOA | `sector:u8,confidence:u8` | zero |
| Dock to phone | `91` | ORIENTATION | `sector:u8,angleDeciDeg:i16LE` | zero |
| Dock to phone | `92` | FAULT | `code:u8,latched:u8` | zero |
| Dock to phone | `93` | STATE | `mode:u8,safe:u8` | zero |

`confidence` is decimal `0..100`. `latched` and `safe` are exactly `0` or `1`. ORIENTATION accepts the full signed i16 range. ACK, NACK, and COMPLETED must carry one of the seven command type bytes and it must equal the outstanding command's type.

Low-confidence DOA is valid protocol data and remains distinguishable from malformed confidence above 100. The named range and overcurrent conformance fixtures exercise opaque FAULT values `01` and `02`; those fixture names do not assign a firmware code registry.

## Session and correlation guard

- Sequence zero is reserved for unsolicited DOA, ORIENTATION, FAULT, and STATE events. Commands, CAPABILITIES, ACK, NACK, and COMPLETED use `1..65535`.
- A sequence may not be duplicated or reused within one session, including after it becomes terminal. The allocator stops at `65535`; reconnecting starts a new session rather than wrapping ambiguously.
- Each BLE connection supplies a distinct local session token. Frames from a disconnected or previous token are stale even when the wire sequence equals a new command.
- ACK moves a command to accepted state but does not complete it. NACK is terminal. COMPLETED is accepted only after ACK and only for matching sequence and command type.
- Tracking STOP retires every earlier outstanding command. Repeated STOP retires the prior STOP. Later ACK/NACK/COMPLETED frames for retired commands are stale.
- Pending command count is bounded by the caller-selected queue capacity. Overflow rejects the new command without evicting an existing one.
- CAPABILITIES is terminal only for a matching HELLO. Unsolicited events never change command completion state.

A COMPLETED notification can represent physical completion only after it is decoded from the actual TX characteristic and accepted by this guard. The checked-in COMPLETED conformance vector is explicitly marked `simulated-protocol-frame-not-physical-evidence`; tests and the verifier never call it physical success.

## Conformance data

`hardware/dock/src/test/resources/dock-protocol-vectors-v1.json` is canonical JSON generated in deterministic order from the Kotlin codecs. Its adjacent `.sha256` file pins the exact bytes. `scripts/qa/verify-dock-protocol-vectors.sh` verifies source pins, document/vector hashes, all round trips, and deliberate corrupt/stale cases.
