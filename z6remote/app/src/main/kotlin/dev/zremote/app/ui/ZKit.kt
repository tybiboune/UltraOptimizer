package dev.zremote.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Éléments communs aux réglages : ceux du menu rapide (voile, coins de 5 dp, ambre pour ce qui est choisi ou se lance,
 * capitales serrées), repris par la page Outils et la galerie pour que tout se règle de la même façon.
 */

internal val ZShape = RoundedCornerShape(5.dp)
internal val ZVeil = Color.White.copy(alpha = 0.08f)
internal val ZGap = Arrangement.spacedBy(5.dp)

/** Groupe titré : intitulé discret en capitales, puis son contenu. */
@Composable
internal fun ZSection(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth(), verticalArrangement = ZGap) {
        Text(title, Modifier.padding(start = 2.dp, top = 6.dp, bottom = 1.dp).semantics { heading() },
            style = CapsLabel.copy(fontSize = 11.sp, letterSpacing = 0.06.sp), color = Color.White.copy(alpha = 0.55f))
        content()
    }
}

/** Bouton du menu : cellule voilée ; [primary] l'emplit d'ambre (ce qui lance), [danger] le texte en rouge. */
@Composable
internal fun ZButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, primary: Boolean = false, danger: Boolean = false) {
    val filled = primary && enabled
    Row(
        modifier.heightIn(min = 44.dp).clip(ZShape).background(if (filled) Amber else ZVeil)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).alpha(if (enabled) 1f else 0.4f).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, textAlign = TextAlign.Center, maxLines = 2,
            color = when { filled -> Color.Black; danger -> ErrorRed; else -> Color.White.copy(alpha = 0.9f) },
            style = CapsLabel.copy(fontSize = 12.sp, lineHeight = 14.sp, letterSpacing = 0.sp, fontWeight = FontWeight.SemiBold))
    }
}

/** Rangée de boutons de même largeur. */
@Composable
internal fun ZButtons(content: @Composable RowScope.() -> Unit) = Row(Modifier.fillMaxWidth(), horizontalArrangement = ZGap, content = content)

/** Choix exclusifs en cellules du menu, sur [columns] colonnes. */
@Composable
internal fun ZChoices(options: List<MenuOption>, columns: Int = options.size.coerceIn(1, 4), enabled: Boolean = true) {
    Column(verticalArrangement = ZGap) {
        options.chunked(columns).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = ZGap) {
                row.forEach { OptionCell(it, enabled, ZVeil, ZShape) }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** Aide ou état, en petit ; [error] en rouge. */
@Composable
internal fun ZNote(text: String, modifier: Modifier = Modifier, error: Boolean = false) =
    Text(text, modifier.padding(horizontal = 2.dp), style = MaterialTheme.typography.bodySmall,
        color = if (error) ErrorRed else Color.White.copy(alpha = 0.6f))

/** Encadré voilé (carte d'un modèle de scénario, d'un boîtier…). */
@Composable
internal fun ZCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().clip(ZShape).background(ZVeil).padding(10.dp), verticalArrangement = ZGap, content = content)

@Composable
private fun zFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = Amber, unfocusedBorderColor = Color.White.copy(alpha = 0.16f), focusedLabelColor = Amber,
    unfocusedLabelColor = Color.White.copy(alpha = 0.55f), cursorColor = Amber,
    focusedContainerColor = ZVeil, unfocusedContainerColor = ZVeil, disabledContainerColor = ZVeil,
)

/** Saisie libre (nom, serveur…), aux couleurs du menu. */
@Composable
internal fun ZField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, keyboard: KeyboardType = KeyboardType.Text) =
    OutlinedTextField(value, onChange, modifier, label = { Text(label) }, singleLine = true, shape = ZShape, colors = zFieldColors(),
        keyboardOptions = KeyboardOptions(keyboardType = keyboard))

/** Mot de passe : jamais conservé hors de son état. */
@Composable
internal fun ZSecureField(label: String, state: TextFieldState, modifier: Modifier = Modifier) =
    OutlinedSecureTextField(state, modifier, label = { Text(label) }, shape = ZShape, colors = zFieldColors())
