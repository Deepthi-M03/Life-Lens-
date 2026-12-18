package com.lifelens.core.database

import androidx.room.TypeConverter

/** Enums are stored by name, so reordering enum constants never changes stored meaning. */
internal class Converters {
    @TypeConverter
    fun recoveryPhaseToString(phase: RecoveryPhase): String = phase.name

    /** An unknown stored value fails loudly rather than silently mapping to a phase. */
    @TypeConverter
    fun stringToRecoveryPhase(value: String): RecoveryPhase = RecoveryPhase.valueOf(value)
}
