package com.isaac.ridelab.ui.route

import android.annotation.SuppressLint
import android.graphics.Color
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.isaac.ridelab.data.model.SimulatedRoute
import com.isaac.ridelab.data.model.SimulatedRoutePoint
import com.isaac.ridelab.data.model.SimulatedRoutePosition
import org.json.JSONArray
import java.io.ByteArrayInputStream

/** The same Leaflet + OpenStreetMap stack CyclingClaw uses, rendered in an offline HTML shell. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun SimulatedRouteMap(
    route: SimulatedRoute,
    position: SimulatedRoutePosition?,
    loadTile: (z: Int, x: Int, y: Int) -> ByteArray?,
    modifier: Modifier = Modifier,
    interactive: Boolean = false,
    komPosition: SimulatedRoutePosition? = null,
) {
    val tileProvider = rememberUpdatedState(loadTile)
    val latestPosition = rememberUpdatedState(position)
    val holder = remember { MapHolder() }
    var pageReady by remember { mutableStateOf(false) }
    val polyline = remember(route.points) { routePolylineJson(route.points) }

    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                setBackgroundColor(Color.TRANSPARENT)
                settings.javaScriptEnabled = true
                settings.allowFileAccess = true
                settings.allowContentAccess = false
                settings.allowFileAccessFromFileURLs = false
                settings.allowUniversalAccessFromFileURLs = false
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        pageReady = true
                    }

                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true

                    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                        val uri = request?.url ?: return blockedResponse()
                        if (uri.scheme == "file") return null // bundled Leaflet JS/CSS/images
                        if (uri.host == MAP_HOST && uri.path?.startsWith("/map-tiles/") == true) {
                            val parts = uri.pathSegments
                            if (parts.size == 4 && parts[3].endsWith(".png")) {
                                val z = parts[1].toIntOrNull()
                                val x = parts[2].toIntOrNull()
                                val y = parts[3].removeSuffix(".png").toIntOrNull()
                                if (z != null && x != null && y != null) {
                                    val bytes = tileProvider.value(z, x, y) ?: return blockedResponse()
                                    return WebResourceResponse(
                                        "image/png", null, 200, "OK",
                                        mapOf("Cache-Control" to "max-age=86400"),
                                        ByteArrayInputStream(bytes)
                                    )
                                }
                            }
                        }
                        return blockedResponse()
                    }
                }
                loadUrl("file:///android_asset/route_map.html")
                holder.webView = this
            }
        }
    )
    DisposableEffect(Unit) {
        onDispose {
            holder.webView?.stopLoading()
            holder.webView?.destroy()
            holder.webView = null
        }
    }
    LaunchedEffect(pageReady, route.points) {
        if (!pageReady) return@LaunchedEffect
        val webView = holder.webView ?: return@LaunchedEffect
        webView.evaluateJavascript(
            "window.RideLabMap && RideLabMap.showRoute($polyline, $interactive);",
            null
        )
        latestPosition.value?.let { p ->
            webView.evaluateJavascript("window.RideLabMap && RideLabMap.setPosition(${p.lat}, ${p.lng});", null)
        }
    }
    LaunchedEffect(pageReady, position?.lat, position?.lng) {
        if (!pageReady) return@LaunchedEffect
        val p = latestPosition.value ?: return@LaunchedEffect
        val webView = holder.webView ?: return@LaunchedEffect
        webView.evaluateJavascript("window.RideLabMap && RideLabMap.setPosition(${p.lat}, ${p.lng});", null)
    }
    LaunchedEffect(pageReady, route.points, komPosition?.lat, komPosition?.lng) {
        if (!pageReady) return@LaunchedEffect
        val webView = holder.webView ?: return@LaunchedEffect
        val kom = komPosition
        if (kom == null) {
            webView.evaluateJavascript("window.RideLabMap && RideLabMap.clearKom();", null)
        } else {
            webView.evaluateJavascript(
                "window.RideLabMap && RideLabMap.setKom(${kom.lat}, ${kom.lng});", null
            )
        }
    }
}

private class MapHolder { var webView: WebView? = null }

private const val MAP_HOST = "ridelab.invalid"

private fun blockedResponse() = WebResourceResponse(
    "text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0))
)

/** Keep the WebView payload bounded; Leaflet draws the reduced polyline while the marker uses the full route. */
internal fun routePolylineJson(points: List<SimulatedRoutePoint>, maxPoints: Int = 2_000): String {
    val array = JSONArray()
    if (points.isNotEmpty()) {
        val step = maxOf(1, (points.size + maxPoints - 1) / maxPoints)
        for (i in points.indices step step) {
            array.put(JSONArray().put(points[i].lat).put(points[i].lng))
        }
        if ((points.size - 1) % step != 0) array.put(JSONArray().put(points.last().lat).put(points.last().lng))
    }
    return array.toString()
}
