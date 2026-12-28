# Device diagnostics and ride data log

For real-trainer adaptation work RideLab writes a **local-only**, append-only diagnostics
file for every app process. Nothing in this file is uploaded and no new permission or
network dependency is introduced.

## Location and retention

```
filesDir/diagnostics/ridelab-<yyyyMMdd-HHmmss-SSS>.log
```

In a debug build (the current real-device workflow):

```bash
adb exec-out run-as com.isaac.ridelab ls -l files/diagnostics
adb exec-out run-as com.isaac.ridelab cat files/diagnostics/ridelab-<timestamp>.log > ridelab-device.log
```

The logger keeps the newest 30 session files and drops older files. The Android logcat
tag `RideLabDiag` mirrors the same lines; the file is the durable copy and is written
without truncation for the session (each line is flushed directly).

## In-app live view

**Settings → Diagnostics → Live raw data** opens a live view of the same events.
It shows the newest 500 entries newest-first, with timestamp, category and full
monospaced message, and has a Pause/Resume button to hold a snapshot while reading.
The view never replaces the durable file: the complete session continues to be
appended under `filesDir/diagnostics` (latest 30 sessions retained).

## What is captured

Every line starts with an offset timestamp and a category.

- Header: app version/package, Android version/SDK, phone manufacturer/model/brand,
  device and build fingerprint.
- `SCAN`: every distinct scan metadata snapshot per scan session — address, names/alias,
  bond state, device type/class, RSSI, tx power, connectability, legacy flag, advertising
  SID, primary/secondary PHY, periodic interval, data status, flags, service UUIDs,
  service data, manufacturer-specific data, classified types, raw scan record bytes and
  length. Raw bytes are included so nothing parseable is lost.
- `DEVICE`: the selected `DiscoveredDevice` metadata when a connect is requested.
- `GATT`: the full discovered tree for trainer, heart-rate sensor and both external power
  meters — all services, characteristics, property bits and names, cached values and all
  descriptors. This includes the Device Information service's characteristic UUIDs.
- `CAPABILITY`: final protocol and the chosen ERG adapter (`adapterId`), power range,
  limit source, automatic ERG / indoor simulation support and issue.
- `FTMS` / `FEC`: feature/range reads, selected adapter, subscription state, control
  writes, status/indication transitions, write completions and failures.
- `PACKET`: every raw incoming measurement/control notification and every raw outgoing
  control frame, with role, address, characteristic UUID, length and hex bytes.
- `TARGET` / `SIMULATION`: requested watts/grade, owner, protocol, adapter and accepted
  result.
- `RIDE`: ACTIVE/PAUSED/RESUMED/STOPPING/COMPLETED markers with session ID and elapsed.
- `RIDE_SAMPLE`: every sample actually persisted by the recorder at the configured
  1–4 Hz — session id, epoch/elapsed timestamps, trainer power, cadence, heart rate,
  requested target, both external power meters, speed, resistance and device addresses.

GATT values that the app normally reads are included; the log does not issue additional
GATT reads purely to query optional Device Information strings. Their raw advertisement
forms (name, manufacturer-specific data) are still captured, and the DIS service tree is
listed when present.
