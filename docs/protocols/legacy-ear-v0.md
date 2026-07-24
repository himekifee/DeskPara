# Legacy Ear Protocol v0

Status: frozen. Any change to a pinned source hash, GATT identity, packet byte, range, or semantic mapping requires a new protocol version.

## Authority

The protocol is derived from source, not README prose. `legacy-ear-v0.sources.sha256` pins the exact bytes read from the external `catear` tree:

| Source | SHA-256 |
| --- | --- |
| `firmware/src/main.cpp` | `1eeb07e552945fec0e95df716af26f6a113ec1b53789f40b8541bff3372586c9` |
| `firmware/lib/catears_core/src/command_packet.cpp` | `be7c214cda969621dec5aa8e301edc0b70dd520bea16894abe47a10d35471235` |
| `firmware/lib/catears_core/src/command_packet.hpp` | `1d968f625ac590beea1eecce760aaa4a6b55fee9f86d3df1d0aa7f4e2bea70c4` |
| `actions/protocol.ts` | `252b81e6559e3b968ff3eadc94d821574d621d61939d88a85405327a02d9abea` |

## GATT contract

| Field | Frozen value |
| --- | --- |
| Advertised device name | `CatEars` |
| Service UUID | `6e400001-b5a3-f393-e0a9-e50e24dcca9e` |
| RX characteristic UUID | `6e400002-b5a3-f393-e0a9-e50e24dcca9e` |
| RX properties | `WRITE` and `WRITE_NO_RESPONSE` |
| Android write type | `BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT` (`2`) |

Android always submits exactly one complete packet as one write-with-response operation. There is no fragmentation, multi-write assembly, byte-order field, checksum, version byte, acknowledgement, or completion frame in v0.

## Packets

All values below are hexadecimal bytes unless a decimal range is stated.

| Command | Packet | Validation |
| --- | --- | --- |
| SetAngle | `CA 10 channel angle` | `channel` is decimal `1..4`; `angle` is decimal `30..120` |
| Reset | `CA 11 00 00` | reserved bytes must be zero |
| Happy | `CA 12 00 00` | reserved bytes must be zero |
| Listen | `CA 13 00 00` | reserved bytes must be zero |
| SaveNeutral | `CA 14 00 00` | firmware names this command `Calibrate`; reserved bytes must be zero |
| Excited | `CA 15 00 00` | reserved bytes must be zero |
| Curious | `CA 16 00 00` | reserved bytes must be zero |
| Alert | `CA 17 00 00` | reserved bytes must be zero |
| Shy | `CA 18 00 00` | reserved bytes must be zero |
| SetPose | `CA 19 a1 a2 a3 a4` | each absolute angle is decimal `30..120` |

SetAngle and SetPose exist only in the internal wire codec and conformance tests. They are not model-facing controls.

## Semantic actions

The public app-facing type accepts only these semantic actions:

| Semantic action | Firmware command |
| --- | --- |
| `relax` | Reset (`CA 11 00 00`) |
| `sleepy` | Reset (`CA 11 00 00`) |
| `alert` | Alert (`CA 17 00 00`) |
| `listen` | Listen (`CA 13 00 00`) |
| `happy` | Happy (`CA 12 00 00`) |
| `twitch` | Curious (`CA 16 00 00`) |
| `confused` | Curious (`CA 16 00 00`) |

`LegacyEarEncodedWrite` describes transport bytes, the required Android write type, and the one-packet write boundary only. A successful GATT callback is transport acceptance. Neither the codec nor v0 can represent physical action completion.
