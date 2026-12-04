package dev.zremote.app.ui

import androidx.compose.material3.Icon
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.zremote.app.R
import dev.zremote.camera.AfArea
import dev.zremote.camera.AfServo
import dev.zremote.camera.AfSubject
import dev.zremote.camera.Focus
import dev.zremote.ptp.NikonProp

/** Schéma de la zone AF dans le cadre de l'image. */
internal fun DrawScope.drawArea(area: AfArea, frame: Color, c: Color = Amber) {
    drawRect(frame, style = Stroke(2f))
    val cx = size.width / 2; val cy = size.height / 2
    fun box(w: Float, h: Float, x: Float = cx, y: Float = cy) = drawRect(c, Offset(x - w / 2, y - h / 2), Size(w, h), style = Stroke(3f))
    fun dots(n: Int) {
        val step = size.height / 9
        for (i in -(n / 2)..(n / 2)) for (j in -(n / 2)..(n / 2)) if (i != 0 || j != 0) drawCircle(c.copy(alpha = 0.6f), 1.8f, Offset(cx + i * step, cy + j * step))
    }
    fun brackets(x: Float, y: Float, w: Float, h: Float) {
        val l = minOf(w, h) / 3
        listOf(Offset(x, y) to (1 to 1), Offset(x + w, y) to (-1 to 1), Offset(x, y + h) to (1 to -1), Offset(x + w, y + h) to (-1 to -1)).forEach { (o, d) ->
            drawLine(c, o, Offset(o.x + d.first * l, o.y), 3f); drawLine(c, o, Offset(o.x, o.y + d.second * l), 3f)
        }
    }
    val u = size.height
    when (area) {
        AfArea.PINPOINT -> box(u * 0.1f, u * 0.1f)
        AfArea.SINGLE -> box(u * 0.2f, u * 0.2f)
        AfArea.DYNAMIC_S -> { box(u * 0.16f, u * 0.16f); dots(3) }
        AfArea.DYNAMIC_M -> { box(u * 0.16f, u * 0.16f); dots(5) }
        AfArea.DYNAMIC_L -> { box(u * 0.16f, u * 0.16f); dots(7) }
        AfArea.WIDE_S -> box(u * 0.45f, u * 0.3f)
        AfArea.WIDE_L -> box(u * 0.75f, u * 0.5f)
        AfArea.WIDE_C1 -> box(u * 1.1f, u * 0.22f)
        AfArea.WIDE_C2 -> box(u * 0.22f, u * 0.7f)
        AfArea.TRACKING_3D -> {
            box(u * 0.2f, u * 0.2f, cx + u * 0.35f, cy - u * 0.1f)
            drawLine(c.copy(alpha = 0.6f), Offset(cx - u * 0.5f, cy + u * 0.2f), Offset(cx + u * 0.2f, cy - u * 0.05f), 2f)
        }
        AfArea.SUBJECT_TRACKING -> { drawCircle(c.copy(alpha = 0.5f), u * 0.14f, Offset(cx, cy)); brackets(cx - u * 0.22f, cy - u * 0.22f, u * 0.44f, u * 0.44f) }
        AfArea.AUTO -> { brackets(6f, 6f, size.width - 12f, size.height - 12f); drawCircle(c.copy(alpha = 0.5f), u * 0.12f, Offset(cx + u * 0.3f, cy)) }
    }
}

fun areaHint(a: AfArea): Int = when (a) {
    AfArea.PINPOINT -> R.string.area_hint_pinpoint
    AfArea.SINGLE -> R.string.area_hint_single
    AfArea.DYNAMIC_S, AfArea.DYNAMIC_M, AfArea.DYNAMIC_L -> R.string.area_hint_dynamic
    AfArea.WIDE_S, AfArea.WIDE_L -> R.string.area_hint_wide
    AfArea.WIDE_C1, AfArea.WIDE_C2 -> R.string.area_hint_custom
    AfArea.TRACKING_3D -> R.string.area_hint_tracking_3d
    AfArea.SUBJECT_TRACKING -> R.string.area_hint_subject_tracking
    AfArea.AUTO -> R.string.area_hint_auto
}
