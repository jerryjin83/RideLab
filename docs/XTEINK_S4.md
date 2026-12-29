# XTEINK S4 adaptation

RideLab supports Android 11 (API 30) and adds a presentation-only profile for
the XTEINK S4 E-Ink device. BLE sampling, ride recording, ERG control, automatic
reconnection, workout timing and network protocols are unchanged.

## Android 11

- `minSdk` is 30; `targetSdk` remains 36.
- API 30 declares and requests `ACCESS_FINE_LOCATION` (plus legacy `BLUETOOTH`
  and `BLUETOOTH_ADMIN` manifest permissions). BLE scanning also requires the
  system Location service to be enabled. RideLab reports `LOCATION_REQUIRED`
  and offers a direct link to the system Location settings.
- API 31+ keeps the existing `BLUETOOTH_SCAN` and `BLUETOOTH_CONNECT` runtime
  permissions. The manifest keeps the legacy permissions limited with
  `maxSdkVersion="30"`.

Permission selection is centralized in
`ble/BluetoothPermissionPolicy.kt`. Scanning and `MainActivity` use the scan
permissions; `RideRecordingService`, `FtmsClient` and `HeartRateClient` use the
connection permissions. On Android 11 that connection check is the install-time
`BLUETOOTH` permission, while Android 12+ uses `BLUETOOTH_CONNECT`. This keeps
ride start, GATT connection and reconnection from incorrectly requiring an
Android 12 runtime permission on API 30.

## Display profile

`ui/theme/RideDisplayProfile.kt` detects an XTEINK device only when the
manufacturer matches XTEINK (or 阅星瞳/阅星曈) and the model/device contains S4.
The profile is a static composition local and never enters the BLE or repository
layers.

- Ink mode forces the high-contrast light scheme (white surfaces, black text and
  borders), regardless of system dark mode or the selected palette.
- All ink and compact optimisations are enabled only when the device is
  identified as XTEINK S4. Screen width alone never enables them. On the S4 the
  layout tightens Home spacing and uses an icon-only bottom navigation with
  accessible titles.
- Ink mode removes decorative gradients, glow, pulse animations, crossfades,
  reorder animations and colour/size animations on the main paths.
- Home keeps ride recovery, connected devices/devices entry, start, CyclingClaw
  calendar, workout library and simulated routes. Profile metric cards and the
  recent-ride card are hidden; those values and history remain available on
  their existing screens.
- Ride keeps live metrics, ERG/trainer controls, ride controls and workout
  controls. Live charts, Strava banners, floating simulated maps and the
  floating course HUD are not composed.
- History keeps the list, summary, course-structure card and recording details.
  Telemetry, power-distribution, peak-power charts and ride maps are not composed.
- CyclingClaw calendar cards still show their drawn workout profile; this is a
  static structure and uses the existing ZWO parsing/cache path. On ink, workout
  profile bars use gray levels instead of the zone colors, and the active workout
  card omits its moving progress cursor and share bar to avoid repeated redraws.
- The simulated-route preview omits its Leaflet map, tile attribution and Street
  View switch on ink. Route summary and the elevation profile remain available,
  and the ride-start action stays fixed above the app navigation.

## Energy behavior on ink

- An active E-Ink ride does **not** set `keepScreenOn`. The system timeout can put
  the display and Activity to sleep while the foreground service keeps BLE
  connections, ERG, workout timing and 1–4 Hz recording alive.
- UI elapsed/stale clocks and the high-frequency trainer, heart-rate, power-meter,
  ride and workout state collectors are lifecycle-aware and stop while the screen
  is not STARTED. They refresh immediately when the device resumes.
- Live notification and home-widget updates run at 1 Hz while the screen is
  interactive and back off to 10 seconds when it is off. The notification
  chronometer still ticks independently and recording cadence is unchanged.
- The simulated-route preview does not request tiles or Street View on ink; the
  optional riding HUD/maps were already omitted. These changes reduce CPU, radio
  and display work without changing service/BLE behavior.

The profile was validated on a physical XTEINK S4 reporting
`Build.MANUFACTURER=XTEINK`, `Build.MODEL=S4`, `Build.DEVICE=S4`,
Android 11 / API 30 and 480×800 at 219 dpi. Android 11 fine-location request,
Bluetooth scanning/real advertisements, permission wording and foreground ride
recording were checked on that device. If another firmware changes these
identifiers, update `RideDisplayProfileDetector` and its unit tests. Real
trainer/HR GATT behavior, ERG and multi-hour battery/ghosting still require
hardware-in-the-loop verification with those sensors attached.
