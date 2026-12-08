package com.instacart.formula.runtime

import com.instacart.formula.Formula

internal interface FormulaManager<Input, Output> {
    /**
     * Sets validation mode before running an identical evaluation to verify that
     * inputs and outputs do not change.
     */
    fun setValidationRun(isValidationEnabled: Boolean)

    /**
     * Calls [Formula.evaluate] and after evaluation, it will process the new state
     * by cleaning up detached child formulas, terminating old actions, and then starting
     * new ones. If at any given point there is a state change, it will run [Formula.evaluate].
     *
     * It will handle formula state changes internally and return the last [Output].
     */
    fun run(input: Input): Output

    /**
     * Returns the last output (which may be null), or calls [onMissing] if no output exists.
     */
    fun lastOutputOrElse(onMissing: () -> Output): Output

    fun isTerminated(): Boolean
}
