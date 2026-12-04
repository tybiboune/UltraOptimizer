package dev.zremote.app

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.Button
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import dev.zremote.camera.ControllerState
import dev.zremote.camera.PropFormat
import dev.zremote.ptp.Prop

/** État affiché par le widget (testable sans Android). */
data class WidgetState(val model: String?, val battery: String?)

/** Widget d'écran d'accueil : état du boîtier et bouton de déclenchement. */
class ShutterWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val session = (context.applicationContext as ZRemoteApp).session
        provideContent {
            val st by session.controller.state.collectAsState()
            val props by session.controller.properties.collectAsState()
            val battery = props[Prop.BATTERY_LEVEL]?.let { PropFormat.format(Prop.BATTERY_LEVEL, it.current) }
            GlanceTheme { WidgetContent(WidgetState((st as? ControllerState.Connected)?.info?.model, battery), context) }
        }
    }
}

@Composable
fun WidgetContent(state: WidgetState, context: Context) {
    Column(
        GlanceModifier.fillMaxSize().background(GlanceTheme.colors.widgetBackground).padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(state.model ?: context.getString(R.string.tile_disconnected),
            style = TextStyle(fontWeight = FontWeight.Bold, fontSize = 14.sp, color = GlanceTheme.colors.onSurface))
        state.battery?.let { Text(context.getString(R.string.widget_battery, it), style = TextStyle(fontSize = 12.sp, color = GlanceTheme.colors.onSurfaceVariant)) }
        if (state.model != null) Button(context.getString(R.string.widget_shoot), actionRunCallback<ShootAction>(), GlanceModifier.padding(top = 8.dp))
    }
}

class ShootAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val session = (context.applicationContext as ZRemoteApp).session
        if (session.controller.state.value is ControllerState.Connected) runCatching { session.controller.capture() }
    }
}

class ShutterWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ShutterWidget()
}
