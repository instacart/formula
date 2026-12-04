package com.instacart.formula.actions

import com.instacart.formula.Action
import com.instacart.formula.Cancelable
import kotlinx.coroutines.CoroutineScope

internal class EmitterAction(
    private val actionKey: Any? = null,
) : Action<Unit> {
    @Volatile
    private var emitter: Action.Emitter<Unit>? = null

    override fun start(
        scope: CoroutineScope,
        emitter: Action.Emitter<Unit>,
    ): Cancelable? {
        this.emitter = emitter
        return null
    }

    override fun key(): Any? = actionKey

    fun emit() {
        checkNotNull(emitter) { "Action has not started" }.onEvent(Unit)
    }
}
