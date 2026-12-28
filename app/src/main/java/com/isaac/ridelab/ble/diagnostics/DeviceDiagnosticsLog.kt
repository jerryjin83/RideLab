package com.isaac.ridelab.ble.diagnostics

import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.le.ScanResult
import android.content.Context
import android.os.Build
import android.util.Log
import com.isaac.ridelab.ble.BleUuids
import com.isaac.ridelab.ble.control.TrainerCapabilities
import com.isaac.ridelab.data.model.LiveRideData
import java.io.File
import java.io.FileOutputStream
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Local, file-backed diagnostics for real trainer adaptation work.
 *
 * The Android log remains the live view. This file keeps the complete records
 * across process death: every scan snapshot, full GATT tree, resolved ERG
 * adapter, control frames, raw measurement notifications and every saved ride
 * sample. Nothing is uploaded. Files live under filesDir/diagnostics and the
 * latest [MAX_LOGS] app sessions are retained.
 */
data class DeviceDiagnosticsEntry(
    val sequence: Long,
    val timestampMillis: Long,
    val category: String,
    val message: String,
)

object DeviceDiagnosticsLog {
    private const val TAG = "RideLabDiag"
    private const val MAX_LOGS = 30
    private const val MAX_RECENT_ENTRIES = 500
    private val timeFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSXXX")
    private val fileFormat = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS")
    private val lock = Any()
    private var output: FileOutputStream? = null
    private var outputPath: String? = null
    private val scanMetadata = HashMap<String, String>()
    private val nextSequence = AtomicLong(0)
    private val recentEntries = MutableStateFlow<List<DeviceDiagnosticsEntry>>(emptyList())

    /** Live, in-memory copy for the Settings raw-data screen. File logging keeps the full history. */
    val entries = recentEntries.asStateFlow()

    fun initialize(context: Context) {
        synchronized(lock) {
            if (output != null) return
            try {
                val dir = File(context.filesDir, "diagnostics")
                if (!dir.exists() && !dir.mkdirs()) throw IllegalStateException("Cannot create $dir")
                val old = dir.listFiles { file -> file.isFile && file.name.endsWith(".log") }
                    ?.sortedByDescending { it.lastModified() }.orEmpty()
                old.drop((MAX_LOGS - 1).coerceAtLeast(0)).forEach { it.delete() }
                val file = File(dir, "ridelab-${OffsetDateTime.now().format(fileFormat)}.log")
                output = FileOutputStream(file, true)
                outputPath = file.absolutePath
                raw("=== RideLab device diagnostics ===")
                raw("startedAt=${timestamp()} appVersion=${appVersion(context)} " +
                    "package=${context.packageName} android=${Build.VERSION.RELEASE} sdk=${Build.VERSION.SDK_INT} " +
                    "phoneManufacturer=${Build.MANUFACTURER} phoneModel=${Build.MODEL} phoneBrand=${Build.BRAND} " +
                    "phoneDevice=${Build.DEVICE} fingerprint=${Build.FINGERPRINT}")
                Log.i(TAG, "Diagnostic log: ${file.absolutePath}")
            } catch (error: Exception) {
                Log.e(TAG, "Could not open device diagnostics log", error)
                output = null
                outputPath = null
            }
        }
    }

    fun currentPath(): String? = synchronized(lock) { outputPath }

    fun event(category: String, message: String) {
        val now = System.currentTimeMillis()
        val cleanMessage = sanitize(message)
        val line = "${timestamp(now)} [$category] $cleanMessage"
        recentEntries.update { previous ->
            (previous + DeviceDiagnosticsEntry(
                sequence = nextSequence.incrementAndGet(),
                timestampMillis = now,
                category = category,
                message = cleanMessage,
            )).takeLast(MAX_RECENT_ENTRIES)
        }
        synchronized(lock) {
            try { output?.write((line + "\n").toByteArray(Charsets.UTF_8)) }
            catch (error: Exception) {
                Log.e(TAG, "Device diagnostics write failed", error)
                try { output?.close() } catch (_: Exception) {}
                output = null
            }
        }
        Log.d(TAG, line)
    }

    /** Start a fresh scan log snapshot: first observation of every device is recorded. */
    fun beginScan() = synchronized(lock) { scanMetadata.clear() }

    /** Full scan result including every parsed advertisement field and the raw record. */
    fun recordScan(result: ScanResult) {
        try {
            val record = result.scanRecord
            val device = result.device
            val raw = record?.bytes
            val signature = listOf(
                raw?.contentHashCode(), result.isConnectable, result.txPower,
                result.primaryPhy, result.secondaryPhy, result.advertisingSid,
                result.isLegacy, record?.deviceName, device.name,
            ).joinToString("|")
            synchronized(lock) {
                if (scanMetadata.put(device.address, signature) == signature) return
            }
            val services = record?.serviceUuids?.map { it.uuid } ?: emptyList()
            val serviceData = record?.serviceData.orEmpty().entries.joinToString(",") {
                "${it.key.uuid}=${hex(it.value)}"
            }
            val manufacturer = record?.manufacturerSpecificData.let { data ->
                if (data == null) "" else (0 until data.size()).joinToString(",") {
                    "0x${"%04X".format(Locale.US, data.keyAt(it))}=${hex(data.valueAt(it))}"
                }
            }
            event("SCAN",
                "address=${device.address} name=${quote(record?.deviceName ?: device.name)} " +
                "deviceName=${quote(device.name)} alias=${quote(runCatching { device.alias }.getOrNull())} " +
                "bondState=${device.bondState} deviceType=${device.type} " +
                "deviceClass=${device.bluetoothClass?.deviceClass} rssi=${result.rssi} txPower=${result.txPower} " +
                "connectable=${result.isConnectable} legacy=${result.isLegacy} advertisingSid=${result.advertisingSid} " +
                "primaryPhy=${result.primaryPhy} secondaryPhy=${result.secondaryPhy} " +
                "periodicAdvertisingInterval=${result.periodicAdvertisingInterval} dataStatus=${result.dataStatus} " +
                "advertiseFlags=${record?.advertiseFlags} advertisedTxPower=${record?.txPowerLevel} " +
                "serviceUuids=${services.joinToString(",")} serviceData=[$serviceData] " +
                "manufacturerData=[$manufacturer] possibleTypes=${BleUuids.classify(services.toSet())} " +
                "rawScanRecord=${hex(raw)} len=${raw?.size ?: 0}")
        } catch (error: RuntimeException) {
            event("SCAN", "metadata exception address=${runCatching { result.device.address }.getOrNull()} $error")
            Log.e(TAG, "Scan metadata formatting failed", error)
        }
    }

    /** Earlier selected device metadata when a picker result is reconnected without a new scan. */
    fun recordDevice(role: String, device: com.isaac.ridelab.data.model.DiscoveredDevice) {
        event("DEVICE", "role=$role address=${device.address} name=${quote(device.name)} rssi=${device.rssi} " +
            "advertisedServiceUuids=${device.advertisedServices.joinToString(",")} possibleTypes=${device.possibleTypes}")
    }

    /** Full GATT database: device fields, services, characteristics, properties and descriptors. */
    fun recordGatt(role: String, address: String?, name: String?, gatt: BluetoothGatt) {
        try {
            val device = gatt.device
            event("GATT", "role=$role address=${address ?: device.address} name=${quote(name ?: device.name)} " +
                "deviceName=${quote(device.name)} alias=${quote(runCatching { device.alias }.getOrNull())} " +
                "bondState=${device.bondState} deviceType=${device.type} " +
                "deviceClass=${device.bluetoothClass?.deviceClass} serviceCount=${gatt.services.size}")
            for (service in gatt.services) {
                event("GATT", "role=$role address=${address ?: device.address} service=${service.uuid} " +
                    "instance=${service.instanceId} type=${service.type} characteristicCount=${service.characteristics.size}")
                for (characteristic in service.characteristics) {
                    val cached = characteristic.value
                    event("GATT", "role=$role address=${address ?: device.address} " +
                        "characteristicService=${service.uuid} characteristic=${characteristic.uuid} " +
                        "instance=${characteristic.instanceId} properties=0x${characteristic.properties.toString(16)} " +
                        "propertyNames=${propertyNames(characteristic.properties)} " +
                        "descriptorCount=${characteristic.descriptors.size}" +
                        (cached?.let { " cachedValue=${hex(it)}" } ?: ""))
                    for (descriptor in characteristic.descriptors) {
                        event("GATT", "role=$role address=${address ?: device.address} " +
                            "descriptorService=${service.uuid} descriptorCharacteristic=${characteristic.uuid} " +
                            "descriptor=${descriptor.uuid}" +
                            (descriptor.value?.let { " value=${hex(it)}" } ?: ""))
                    }
                }
            }
        } catch (error: RuntimeException) {
            event("GATT", "role=$role address=$address metadata exception: $error")
            Log.e(TAG, "GATT metadata formatting failed", error)
        }
    }

    fun recordCapabilities(role: String, address: String?, capabilities: TrainerCapabilities) {
        event("CAPABILITY", "role=$role address=$address adapter=${capabilities.adapterId} " +
            "protocol=${capabilities.protocol} powerRange=${capabilities.powerRange} " +
            "limitSource=${capabilities.limitSource} automaticErg=${capabilities.automaticErg} " +
            "indoorSimulation=${capabilities.indoorSimulation} issue=${capabilities.issue} " +
            "supportsTargetPower=${capabilities.supportsTargetPower}")
    }

    fun packet(role: String, direction: String, address: String?, characteristic: String?, bytes: ByteArray?) {
        event("PACKET", "role=$role dir=$direction address=$address characteristic=$characteristic " +
            "len=${bytes?.size ?: 0} raw=${hex(bytes)}")
    }

    fun rideEvent(message: String) = event("RIDE", message)

    fun rideSample(sessionId: Long, epochMillis: Long, elapsedMillis: Long, data: LiveRideData) {
        event("RIDE_SAMPLE", "sessionId=$sessionId epochMs=$epochMillis elapsedMs=$elapsedMillis " +
            "trainerPowerW=${data.trainerPowerWatts} cadenceRpm=${data.cadenceRpm} heartRateBpm=${data.heartRateBpm} " +
            "targetW=${data.targetPowerWatts} externalPowerW=${data.externalPowerWatts} " +
            "externalPower2W=${data.externalPowerWatts2} speedKph=${data.speedKph} " +
            "resistance=${data.resistanceLevel} trainer=${data.trainerAddress} hr=${data.heartRateSensorAddress}")
    }

    private fun propertyNames(mask: Int): String = buildList {
        if (mask and BluetoothGattCharacteristic.PROPERTY_BROADCAST != 0) add("BROADCAST")
        if (mask and BluetoothGattCharacteristic.PROPERTY_READ != 0) add("READ")
        if (mask and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0) add("WRITE_NO_RESPONSE")
        if (mask and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) add("WRITE")
        if (mask and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) add("NOTIFY")
        if (mask and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0) add("INDICATE")
        if (mask and BluetoothGattCharacteristic.PROPERTY_SIGNED_WRITE != 0) add("SIGNED_WRITE")
        if (mask and BluetoothGattCharacteristic.PROPERTY_EXTENDED_PROPS != 0) add("EXTENDED_PROPS")
    }.joinToString("|")

    private fun raw(line: String) {
        try { output?.write(("${timestamp()} $line\n").toByteArray(Charsets.UTF_8)) }
        catch (error: Exception) { Log.e(TAG, "Device diagnostics header/write failed", error) }
    }

    private fun timestamp(millis: Long = System.currentTimeMillis()): String =
        OffsetDateTime.ofInstant(java.time.Instant.ofEpochMilli(millis), java.time.ZoneId.systemDefault()).format(timeFormat)

    private fun sanitize(value: String): String =
        value.replace('\n', ' ').replace('\r', ' ')

    private fun quote(value: Any?): String = if (value == null) "null" else
        "\"" + value.toString().replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ") + "\""

    private fun hex(bytes: ByteArray?): String = bytes?.joinToString(" ") {
        "%02X".format(Locale.US, it.toInt() and 0xff)
    }.orEmpty()

    private fun appVersion(context: Context): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "unknown"
    } catch (_: Exception) { "unknown" }
}
