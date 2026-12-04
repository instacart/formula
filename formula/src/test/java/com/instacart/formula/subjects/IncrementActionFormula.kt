package com.instacart.formula.subjects

import com.instacart.formula.Action
import com.instacart.formula.Formula
import com.instacart.formula.Snapshot

internal class IncrementActionFormula : Formula<IncrementActionFormula.Input, Int, Int>() {
    data class Input(
        val action: Action<Unit>?,
    )

    override fun initialState(input: Input): Int = 0

    override fun Snapshot<Input, Int>.evaluate(): Int {
        onAction(input.action)
        return state
    }

    private fun Snapshot<Input, Int>.onAction(action: Action<Unit>?) {
        action?.onEvent {
            transition(state + 1)
        }
    }
}
