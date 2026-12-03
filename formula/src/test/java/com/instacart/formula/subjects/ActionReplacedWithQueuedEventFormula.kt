package com.instacart.formula.subjects

import com.instacart.formula.Action
import com.instacart.formula.Formula
import com.instacart.formula.Snapshot
import com.instacart.formula.subjects.ActionReplacedWithQueuedEventFormula.State
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf

/**
 * The action is keyed by [State.key] and emits two events at once. The first event changes the
 * key, which replaces the action while the second event is still queued.
 */
class ActionReplacedWithQueuedEventFormula : Formula<Unit, State, State>() {
    data class State(
        val key: Int = 1,
        val events: List<String> = emptyList(),
    )

    private var actionStarts = 0

    override fun initialState(input: Unit): State = State()

    override fun Snapshot<Unit, State>.evaluate(): State {
        Action.fromFlow(key = state.key) {
            if (actionStarts++ == 0) flowOf("first", "second") else emptyFlow()
        }.onEvent { event ->
            val nextKey = if (event == "first") state.key + 1 else state.key
            transition(state.copy(key = nextKey, events = state.events + "$event@${state.key}"))
        }
        return state
    }
}
