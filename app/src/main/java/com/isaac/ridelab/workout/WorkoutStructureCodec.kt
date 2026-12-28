package com.isaac.ridelab.workout

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONException

/** A historical course's display name plus its structured workout definition. */
data class WorkoutStructureSnapshot(
    val name: String,
    val definition: WorkoutDefinition,
)

/**
 * Small, versioned snapshot of a workout's steps. Live workout definitions are not
 * persisted elsewhere, so history charts need their own copy. UI cues/authors are
 * intentionally omitted; only duration, type and target are needed to redraw it.
 */
object WorkoutStructureCodec {
    private const val VERSION = 1

    fun encode(definition: WorkoutDefinition, displayName: String): String {
        val steps = JSONArray()
        definition.steps.forEach { step ->
            steps.put(JSONObject().apply {
                put("type", step.type.name)
                put("seconds", step.durationSeconds)
                put("target", targetJson(step.target))
            })
        }
        return JSONObject().apply {
            put("version", VERSION)
            put("name", displayName)
            put("steps", steps)
            put("rampTest", definition.rampTest)
            definition.fixedRamp?.let { put("fixedRamp", JSONObject().put("start", it.startWatts).put("increment", it.incrementWatts)) }
        }.toString()
    }

    fun decode(raw: String?): WorkoutStructureSnapshot? = runCatching {
        val json = JSONObject(raw ?: return null)
        if (json.optInt("version") != VERSION) return null
        val name = json.optString("name").takeIf { it.isNotBlank() } ?: return null
        val rows = json.optJSONArray("steps") ?: return null
        if (rows.length() !in 1..1000) return null
        val steps = ArrayList<WorkoutStep>(rows.length())
        for (index in 0 until rows.length()) {
            val row = rows.optJSONObject(index) ?: return null
            val type = runCatching { WorkoutStepType.valueOf(row.getString("type")) }.getOrNull() ?: return null
            val seconds = row.optInt("seconds")
            val target = targetFromJson(row.optJSONObject("target")) ?: return null
            steps.add(WorkoutStep(type, seconds, target))
        }
        val fixed = json.optJSONObject("fixedRamp")?.let { obj ->
            FixedRamp(obj.optInt("start"), obj.optInt("increment"))
        }
        WorkoutStructureSnapshot(
            name,
            WorkoutDefinition(
                id = null,
                steps = steps,
                rampTest = json.optBoolean("rampTest", false),
                fixedRamp = fixed,
                key = "history:workout",
                customName = name,
            ),
        )
    }.getOrNull()

    private fun targetJson(target: WorkoutTarget): JSONObject = when (target) {
        is WorkoutTarget.FtpPercent -> JSONObject().put("kind", "ftp").put("start", target.fraction).put("end", target.fraction)
        is WorkoutTarget.Ramp -> JSONObject().put("kind", "ramp").put("start", target.startFraction).put("end", target.endFraction)
        is WorkoutTarget.AbsolutePower -> JSONObject().put("kind", "watts").put("watts", target.watts)
        WorkoutTarget.FreeRide -> JSONObject().put("kind", "free")
    }

    private fun targetFromJson(obj: JSONObject?): WorkoutTarget? {
        if (obj == null) return null
        return try {
            when (obj.optString("kind")) {
                "ftp" -> WorkoutTarget.FtpPercent(obj.getDouble("start"))
                "ramp" -> WorkoutTarget.Ramp(obj.getDouble("start"), obj.getDouble("end"))
                "watts" -> WorkoutTarget.AbsolutePower(obj.getInt("watts"))
                "free" -> WorkoutTarget.FreeRide
                else -> null
            }
        } catch (_: JSONException) { null }
    }
}
