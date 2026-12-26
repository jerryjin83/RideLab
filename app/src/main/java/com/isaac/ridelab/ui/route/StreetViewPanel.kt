package com.isaac.ridelab.ui.route

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.isaac.ridelab.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** In-ride Street View preview. Only the current image is held in memory; never persisted. */
@Composable
internal fun StreetViewPanel(state: StreetViewUiState, modifier: Modifier = Modifier) {
    if (state.status == StreetViewStatus.OFF) return
    val decoded by produceState<Pair<Boolean, ImageBitmap?>>(initialValue = false to null, key1 = state.image) {
        value = false to null
        val bytes = state.image
        val bitmap = withContext(Dispatchers.Default) {
            bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }
        }
        value = true to bitmap
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.streetview_title),
            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        when (state.status) {
            StreetViewStatus.IDLE -> StreetViewMessage(R.string.streetview_idle)
            StreetViewStatus.LOADING -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.streetview_loading),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            StreetViewStatus.READY -> {
                val (decodeFinished, bitmap) = decoded
                if (!decodeFinished) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.streetview_loading),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else if (bitmap != null) {
                    Image(bitmap = bitmap,
                        contentDescription = stringResource(R.string.streetview_content_description,
                            (state.distanceMeters ?: 0.0) / 1000.0),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                            .clip(RoundedCornerShape(12.dp)))
                } else {
                    StreetViewMessage(R.string.streetview_unavailable)
                }
                state.distanceMeters?.let {
                    Text(stringResource(R.string.streetview_position, it / 1000.0),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(stringResource(R.string.streetview_attribution),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            StreetViewStatus.NO_COVERAGE -> StreetViewMessage(R.string.streetview_no_coverage)
            StreetViewStatus.NOT_CONFIGURED -> StreetViewMessage(R.string.streetview_not_configured)
            StreetViewStatus.SIGN_IN_REQUIRED -> StreetViewMessage(R.string.streetview_sign_in_required)
            StreetViewStatus.ERROR -> StreetViewMessage(R.string.streetview_unavailable)
            StreetViewStatus.OFF -> Unit
        }
    }
}

@Composable
private fun StreetViewMessage(label: Int) {
    Box(Modifier.fillMaxWidth().height(96.dp)
        .clip(RoundedCornerShape(12.dp))
        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
        .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center) {
        Text(stringResource(label), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
