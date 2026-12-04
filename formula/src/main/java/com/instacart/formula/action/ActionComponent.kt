package com.instacart.formula.action

import com.instacart.formula.Action
import com.instacart.formula.Cancelable
import com.instacart.formula.DeferredAction
import com.instacart.formula.events.ListenerImpl
import com.instacart.formula.lifecycle.LifecycleComponent
import com.instacart.formula.lifecycle.LifecycleScheduler

/**
 * Manages the lifecycle of [Action].
 */
internal class ActionComponent<Input, State, Event> internal constructor(
    private val delegate: ActionDelegate,
    private val action: Action<Event>,
    internal val listener: ListenerImpl<Input, State, Event>,
) : DeferredAction<Event>, Action.Emitter<Event>, LifecycleComponent {
    enum class ActiveState {
        DEFAULT,
        TERMINATED
    }

    @Volatile private var state = ActiveState.DEFAULT

    private var cancelable: Cancelable? = null

    // ==========================================================================
    // LifecycleComponent
    // ==========================================================================

    override fun onAttached(scheduler: LifecycleScheduler) {
        scheduler.scheduleStartEffect(this::start)
    }

    override fun onDetached(scheduler: LifecycleScheduler) {
        // Disable listener for non-terminating action.
        if (action !is TerminateEventAction) {
            listener.performTermination()
        }

        scheduler.scheduleTerminateEffect(this::performTermination)
    }

    override fun performTermination() {
        delegate.inspector?.onActionFinished(delegate.formulaType, this)
        delegate.runSafe { cancelable?.cancel() }
        cancelable = null

        state = ActiveState.TERMINATED
    }

    // ==========================================================================
    // Action.Emitter
    // ==========================================================================

    override fun onEvent(event: Event) {
        if (state != ActiveState.TERMINATED) {
            listener.invoke(event)
        }
    }

    override fun onError(throwable: Throwable) {
        delegate.onActionError(throwable)
    }

    // ==========================================================================
    // Internal
    // ==========================================================================

    internal fun start() {
        if (state != ActiveState.DEFAULT) return

        delegate.inspector?.onActionStarted(delegate.formulaType, this)

        delegate.runSafe {
            cancelable = action.start(delegate.scope, this)
        }
    }
}
