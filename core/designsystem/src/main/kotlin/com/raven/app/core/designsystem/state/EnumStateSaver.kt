package com.raven.app.core.designsystem.state

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import kotlin.enums.EnumEntries

/** Saves the enum name or an existing stable key. Unknown values use the original initializer. */
fun <E : Enum<E>> enumStateSaver(
    entries: EnumEntries<E>,
    key: (E) -> String = { it.name },
): Saver<MutableState<E>, Any> = Saver(
    save = { key(it.value) },
    restore = { saved -> entries.findSavedEnum(saved.enumStateValue(), key)?.let { mutableStateOf(it) } },
)

/** Saves null as an empty key so a cleared selection survives recreation. */
fun <E : Enum<E>> nullableEnumStateSaver(entries: EnumEntries<E>): Saver<MutableState<E?>, Any> = Saver(
    save = { it.value?.name.orEmpty() },
    restore = { saved ->
        val value = saved.enumStateValue()
        if (value == null || value == "") {
            mutableStateOf(null)
        } else {
            entries.findSavedEnum(value)?.let { mutableStateOf<E?>(it) }
        }
    },
)

/** Preserves list order and skips any keys the current enum no longer defines. */
fun <E : Enum<E>> enumListStateSaver(entries: EnumEntries<E>): Saver<MutableState<List<E>>, Any> = Saver(
    save = { state -> state.value.mapTo(ArrayList()) { it.name } },
    restore = { saved ->
        val values = saved.enumStateValue() as? List<*>
        values?.mapNotNull { entries.findSavedEnum(it) }?.let { mutableStateOf(it) }
    },
)

// The old autoSaver put the enum or list inside a MutableState in the saved bundle.
private fun Any.enumStateValue(): Any? = if (this is MutableState<*>) value else this

private fun <E : Enum<E>> EnumEntries<E>.findSavedEnum(saved: Any?, key: (E) -> String = { it.name }): E? =
    firstOrNull { entry -> if (saved is String) key(entry) == saved else entry === saved }
