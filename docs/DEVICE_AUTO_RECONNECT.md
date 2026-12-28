# Reconnect recent devices

RideLab now remembers the last **successfully connected** device for each role:

- trainer
- heart rate
- external power meter 1
- external power meter 2

The device is stored only after the GATT connection moves past connecting (connection,
service discovery, discovery/subscription or streaming states), in the app-private
SharedPreferences file `last_connected_devices.xml`. Simulated devices are never stored.

When the UI returns to the foreground (`MainActivity.onStart → DevicesViewModel.enterForeground`)
and the service is bound, the service attempts a connection for each stored (or still
wanted) role that is not already active. This also applies while a ride is ACTIVE or PAUSED:
a ride is never restarted or cut short. The same restore is attempted after the service
binds while the UI is visible. An in-progress connection is never interrupted.

While a ride remains ACTIVE/PAUSED, any lost trainer/heart-rate/power-meter connection also
recovers in the background without waiting for the UI: retries use a 3, 5, 10, 20, 30 s
backoff (30 s thereafter), reset after success or a new ride, and stop when the ride ends,
the user explicitly disconnects, or a non-transient failure occurs. The recording session,
elapsed clock and existing samples are preserved; during the outage the recorder continues
producing samples with unavailable sensor fields null and resumes live fields once the
device reconnects. The normal `FtmsClient`/`HeartRateClient` paths and logging are used.

The existing minimize policy still disconnects preview (non-ride) connections to release
BLE resources. They are now re-established automatically on return. Explicitly tapping
Disconnect for a role removes its saved entry, so it will not auto-connect again on the
next foreground entry. A manual reconnect is always available from the device picker.

`LastConnectedDeviceStore` contains only device name, address, RSSI, advertised services
and device types. It performs no network I/O. The full diagnostic log records
`RIDE/GATT/...` events as before; auto reconnect uses the same client logs and recent-device
raw data flows.
