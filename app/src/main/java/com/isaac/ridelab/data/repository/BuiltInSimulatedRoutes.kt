package com.isaac.ridelab.data.repository

import android.content.Context
import android.util.Log
import com.isaac.ridelab.data.model.SimulatedRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Roadbooks shipped with RideLab; these are read-only and never enter the imported store. */
object BuiltInSimulatedRoutes {
    const val WULING_WEST_ID = "builtin-wuling-west"

    /** Asset order is also the list order: Taiwan, domestic climbs, then international climbs. */
    private val ASSET_FILES = listOf(
        "routes/wuling_west.json",
        "routes/miaofengshan_archway_summit.json",
        "routes/zheduo_mountain_pass.json",
        "routes/cn_sichuan_balangshan_pass_east_wolong.json",
        "routes/cn_yunnan_baima_snow_mountain_pass_g214.json",
        "routes/cn_shaanxi_xian_qinling_fenshuiling.json",
        "routes/alpe_d_huez.json",
        "routes/mont_ventoux.json",
        "routes/consolidated_segment_passo_stelvio.json",
        "routes/col_du_tourmalet.json",
        "routes/alto_de_l_angliru.json"
    )

    val ids: Set<String> = setOf(
        WULING_WEST_ID,
        "builtin-miaofengshan",
        "builtin-zheduo",
        "builtin-balangshan",
        "builtin-baima-snow-mountain",
        "builtin-qinling-fenshuiling",
        "builtin-alpe-dhuez",
        "builtin-mont-ventoux",
        "builtin-passo-stelvio",
        "builtin-col-du-tourmalet",
        "builtin-angliru"
    )

    suspend fun load(context: Context): List<SimulatedRoute> = withContext(Dispatchers.IO) {
        ASSET_FILES.mapNotNull { file ->
            try {
                val text = context.applicationContext.assets.open(file)
                    .bufferedReader(Charsets.UTF_8).use { it.readText() }
                SimulatedRouteCodec.decode(text) ?: null.also { Log.e(TAG, "Invalid built-in roadbook $file") }
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (error: Exception) {
                Log.e(TAG, "Could not read built-in roadbook $file", error)
                null
            }
        }
    }

    fun isBuiltIn(id: String): Boolean = id in ids

    /** Load either a built-in roadbook or a locally imported one by id. */
    suspend fun loadById(context: Context, id: String): SimulatedRoute? =
        load(context).firstOrNull { it.summary.id == id }
            ?: SimulatedRouteStore(context).load(id)

    private const val TAG = "RideLabRoute"
}
