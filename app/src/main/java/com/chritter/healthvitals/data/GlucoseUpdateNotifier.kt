package com.chritter.healthvitals.data

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** Notifies active UI components when GDH glucose database is updated live. */
object GlucoseUpdateNotifier {
    private val _updates = MutableSharedFlow<Unit>(extraBufferCapacity = 64)
    val updates: SharedFlow<Unit> = _updates.asSharedFlow()

    fun notifyUpdate() {
        _updates.tryEmit(Unit)
    }
}
