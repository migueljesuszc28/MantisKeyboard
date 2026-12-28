package com.example.mantiskeyboard.data.model

import android.content.Context
import android.content.Intent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Assignment
import androidx.compose.material.icons.automirrored.outlined.CallMerge
import androidx.compose.material.icons.automirrored.outlined.CallSplit
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material.icons.filled.StayCurrentPortrait
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.FitScreen
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.rounded.Settings
import androidx.annotation.DrawableRes
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import com.example.mantiskeyboard.R
import com.example.mantiskeyboard.data.repository.ThemeUtils.getKeyboardString
import com.example.mantiskeyboard.ui.settings.SettingsActivity
import com.example.mantiskeyboard.ui.settings.themes.ThemeSettingsActivity
import com.example.mantiskeyboard.viewmodel.KeyboardViewModel

@Immutable
sealed interface QuickActionIcon {
    @Immutable
    data class Vector(val imageVector: ImageVector) : QuickActionIcon

    @Immutable
    data class Drawable(@DrawableRes val resId: Int) : QuickActionIcon
}

@Composable
fun QuickActionIconView(
    icon: QuickActionIcon,
    contentDescription: String?,
    tint: Color,
    modifier: Modifier = Modifier
) {
    when (icon) {
        is QuickActionIcon.Vector -> Icon(
            imageVector = icon.imageVector,
            contentDescription = contentDescription,
            tint = tint,
            modifier = modifier
        )
        is QuickActionIcon.Drawable -> Icon(
            painter = painterResource(icon.resId),
            contentDescription = contentDescription,
            tint = tint,
            modifier = modifier
        )
    }
}

@Immutable
data class QuickActionVisuals(
    val icon: QuickActionIcon,
    val label: String
)

enum class QuickActionId(val key: String) {
    SETTINGS("settings"),
    THEMES("themes"),
    CLIPBOARD("clipboard"),
    PASSWORDS("passwords"),
    LANGUAGE("language"),
    LAYOUT_TOGGLE("layout_toggle"),
    FLOATING_MODE("floating_mode"),
    SPLIT_MODE("split_mode"),
    ONE_HANDED("one_handed"),
    TEXT_EDIT("text_edit"),
    CALCULATOR("calculator"),
    INCOGNITO("incognito"),
    RESIZE("resize");

    companion object {
        const val BAR_SLOT_COUNT = 3

        val DEFAULT_PANEL_ORDER: List<QuickActionId> = entries.toList()
        val DEFAULT_BAR_SLOTS: List<QuickActionId> = listOf(THEMES, CLIPBOARD, PASSWORDS)

        fun fromKey(key: String): QuickActionId? =
            entries.firstOrNull { it.key.equals(key.trim(), ignoreCase = true) }

        fun serialize(actions: List<QuickActionId>): String =
            actions.joinToString(",") { it.key }

        /**
         * Parsea el orden del Panel de Funciones garantizando:
         * - Sin duplicados
         * - Siempre incluye todos los [QuickActionId] existentes (anexando nuevos al final)
         */
        fun parsePanelOrder(csv: String?): List<QuickActionId> {
            if (csv.isNullOrBlank()) return DEFAULT_PANEL_ORDER
            val parsed = csv.split(",")
                .mapNotNull { fromKey(it) }
                .distinct()
            if (parsed.isEmpty()) return DEFAULT_PANEL_ORDER
            val missing = entries.filterNot { it in parsed }
            return parsed + missing
        }

        /**
         * Parsea los 3 accesos directos de la Barra de Sugerencias garantizando:
         * - Exactamente [BAR_SLOT_COUNT] elementos
         * - Sin duplicados entre los 3 espacios
         */
        fun parseBarSlots(csv: String?): List<QuickActionId> {
            if (csv.isNullOrBlank()) return DEFAULT_BAR_SLOTS
            val parsed = csv.split(",")
                .mapNotNull { fromKey(it) }
                .distinct()
                .take(BAR_SLOT_COUNT)
            if (parsed.size == BAR_SLOT_COUNT) return parsed
            val fallbackFill = (DEFAULT_BAR_SLOTS + entries)
                .filterNot { it in parsed }
                .distinct()
            return (parsed + fallbackFill).take(BAR_SLOT_COUNT)
        }

        /**
         * Reordena una lista moviendo el elemento de [fromIndex] a [toIndex].
         */
        fun moveInOrder(
            order: List<QuickActionId>,
            fromIndex: Int,
            toIndex: Int
        ): List<QuickActionId> {
            if (fromIndex == toIndex) return order
            if (fromIndex !in order.indices || toIndex !in order.indices) return order
            val mutable = order.toMutableList()
            val item = mutable.removeAt(fromIndex)
            mutable.add(toIndex, item)
            return mutable
        }

        /**
         * Asigna [action] al espacio [slotIndex] (0..2) de la Barra de Sugerencias.
         * Si [action] ya ocupa otro espacio de la barra, intercambia ambos espacios para evitar duplicados.
         */
        fun assignSlot(
            currentSlots: List<QuickActionId>,
            slotIndex: Int,
            action: QuickActionId
        ): List<QuickActionId> {
            val normalized = if (currentSlots.size == BAR_SLOT_COUNT) {
                currentSlots.toMutableList()
            } else {
                DEFAULT_BAR_SLOTS.toMutableList()
            }
            if (slotIndex !in 0 until BAR_SLOT_COUNT) return normalized
            val existingIndex = normalized.indexOf(action)
            if (existingIndex == slotIndex) return normalized
            if (existingIndex != -1) {
                val previousAtTarget = normalized[slotIndex]
                normalized[slotIndex] = action
                normalized[existingIndex] = previousAtTarget
            } else {
                normalized[slotIndex] = action
            }
            return normalized
        }
    }
}

@Composable
fun QuickActionId.resolveVisuals(
    currentLocale: String,
    isQwerty: Boolean,
    isFloatingMode: Boolean,
    isSplitMode: Boolean,
    isOneHandedMode: Boolean = false,
    isIncognitoMode: Boolean = false
): QuickActionVisuals {
    val context = LocalContext.current
    return when (this) {
        QuickActionId.SETTINGS -> QuickActionVisuals(
            icon = QuickActionIcon.Vector(Icons.Rounded.Settings),
            label = context.getKeyboardString(R.string.fn_settings, currentLocale)
        )
        QuickActionId.THEMES -> QuickActionVisuals(
            icon = QuickActionIcon.Vector(Icons.Outlined.Palette),
            label = context.getKeyboardString(R.string.fn_themes, currentLocale)
        )
        QuickActionId.CLIPBOARD -> QuickActionVisuals(
            icon = QuickActionIcon.Vector(Icons.AutoMirrored.Outlined.Assignment),
            label = context.getKeyboardString(R.string.fn_clipboard, currentLocale)
        )
        QuickActionId.PASSWORDS -> QuickActionVisuals(
            icon = QuickActionIcon.Vector(Icons.Default.Key),
            label = context.getKeyboardString(R.string.fn_passwords, currentLocale)
        )
        QuickActionId.LANGUAGE -> QuickActionVisuals(
            icon = QuickActionIcon.Vector(Icons.Default.Language),
            label = context.getKeyboardString(R.string.fn_language, currentLocale)
        )
        QuickActionId.LAYOUT_TOGGLE -> QuickActionVisuals(
            icon = QuickActionIcon.Drawable(if (isQwerty) R.drawable.ic_hexagon else R.drawable.ic_keyboard),
            label = if (isQwerty) {
                context.getKeyboardString(R.string.fn_layout_hexagonal, currentLocale)
            } else {
                context.getKeyboardString(R.string.fn_layout_qwerty, currentLocale)
            }
        )
        QuickActionId.FLOATING_MODE -> QuickActionVisuals(
            icon = QuickActionIcon.Vector(if (isFloatingMode) Icons.Outlined.FitScreen else Icons.Outlined.AspectRatio),
            label = if (isFloatingMode) {
                context.getKeyboardString(R.string.floating_keyboard_dock, currentLocale)
            } else {
                context.getKeyboardString(R.string.floating_keyboard_title, currentLocale)
            }
        )
        QuickActionId.SPLIT_MODE -> QuickActionVisuals(
            icon = QuickActionIcon.Vector(if (isSplitMode) Icons.AutoMirrored.Outlined.CallMerge else Icons.AutoMirrored.Outlined.CallSplit),
            label = if (isSplitMode) {
                context.getKeyboardString(R.string.split_keyboard_unsplit, currentLocale)
            } else {
                context.getKeyboardString(R.string.fn_split_keyboard, currentLocale)
            }
        )
        QuickActionId.ONE_HANDED -> QuickActionVisuals(
            icon = QuickActionIcon.Vector(Icons.Default.StayCurrentPortrait),
            label = if (isOneHandedMode) {
                context.getKeyboardString(R.string.fn_one_handed_exit, currentLocale)
            } else {
                context.getKeyboardString(R.string.fn_one_handed, currentLocale)
            }
        )
        QuickActionId.TEXT_EDIT -> QuickActionVisuals(
            icon = QuickActionIcon.Vector(Icons.Default.TextFields),
            label = context.getKeyboardString(R.string.fn_text_edit, currentLocale)
        )
        QuickActionId.CALCULATOR -> QuickActionVisuals(
            icon = QuickActionIcon.Vector(Icons.Default.Calculate),
            label = context.getKeyboardString(R.string.fn_calculator, currentLocale)
        )
        QuickActionId.INCOGNITO -> QuickActionVisuals(
            icon = QuickActionIcon.Vector(Icons.Default.VisibilityOff),
            label = if (isIncognitoMode) {
                context.getKeyboardString(R.string.fn_incognito_active, currentLocale)
            } else {
                context.getKeyboardString(R.string.fn_incognito, currentLocale)
            }
        )
        QuickActionId.RESIZE -> QuickActionVisuals(
            icon = QuickActionIcon.Vector(Icons.Default.OpenWith),
            label = context.getKeyboardString(R.string.fn_resize, currentLocale)
        )
    }
}

fun QuickActionId.execute(
    context: Context,
    viewModel: KeyboardViewModel?,
    onSettings: (() -> Unit)? = null
) {
    when (this) {
        QuickActionId.SETTINGS -> {
            if (onSettings != null) {
                onSettings()
            } else if (viewModel != null) {
                viewModel.onSettingsClick()
            } else {
                context.startActivity(
                    Intent(context, SettingsActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            }
        }
        QuickActionId.THEMES -> {
            context.startActivity(
                Intent(context, ThemeSettingsActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        }
        QuickActionId.CLIPBOARD -> {
            viewModel?.setCurrentView("clipboard", context)
        }
        QuickActionId.PASSWORDS -> {
            viewModel?.setCurrentView("credentials", context)
        }
        QuickActionId.LANGUAGE -> {
            viewModel?.setCurrentView("languages", context)
        }
        QuickActionId.LAYOUT_TOGGLE -> {
            viewModel?.toggleLayoutType(context)
        }
        QuickActionId.FLOATING_MODE -> {
            viewModel?.toggleFloatingMode(context)
        }
        QuickActionId.SPLIT_MODE -> {
            viewModel?.toggleSplitMode(context)
        }
        QuickActionId.ONE_HANDED -> {
            viewModel?.toggleOneHandedMode(context)
        }
        QuickActionId.TEXT_EDIT -> {
            viewModel?.setCurrentView("text_edit", context)
        }
        QuickActionId.CALCULATOR -> {
            viewModel?.setCurrentView("calculator", context)
        }
        QuickActionId.INCOGNITO -> {
            viewModel?.toggleIncognitoMode()
        }
        QuickActionId.RESIZE -> {
            viewModel?.startResizeMode(context)
        }
    }
}
