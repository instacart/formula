package com.instacart.formula

import com.instacart.formula.batch.BatchManager
import com.instacart.formula.runtime.CascadingFormulaException
import com.instacart.formula.runtime.FormulaManagerImpl
import com.instacart.formula.runtime.ManagerDelegate
import com.instacart.formula.plugin.Dispatcher
import com.instacart.formula.plugin.FormulaError
import com.instacart.formula.utils.SynchronizedUpdateQueue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.util.LinkedList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Runs a [Formula], accepting input updates and delivering its output. Both types may be nullable.
 */
class FormulaRuntime<Input, Output>(
    coroutineContext: CoroutineContext = EmptyCoroutineContext,
    private val formula: IFormula<Input, Output>,
    private val config: RuntimeConfig,
) : ManagerDelegate, BatchManager.Executor {
    override val scope = CoroutineScope(
        context = coroutineContext + SupervisorJob(parent = coroutineContext[Job])
    )

    override val formulaType: Class<*> = formula.type()

    override val inspector = FormulaPlugins.inspector(
        type = formula.type(),
        local = config.inspector,
    )
    override val defaultDispatcher: Dispatcher = config.defaultDispatcher ?: FormulaPlugins.defaultDispatcher()
    override val isValidationConfigured: Boolean = config.isValidationEnabled

    override val queue: SynchronizedUpdateQueue = SynchronizedUpdateQueue(
        onEmpty = { emitOutputIfNeeded() }
    )

    /**
     * Global batched event manager.
     */
    override val batchManager = BatchManager(this)

    private val isValidationEnabled = config.isValidationEnabled
    private val implementation = formula.implementation

    @Volatile
    private var manager: FormulaManagerImpl<Input, *, Output>? = null

    private var input: Any? = NONE
    private var key: Any? = null

    /**
     * Used by [executeBatch] to disable running while we queue up batched updates.
     */
    private var isRunEnabled: Boolean = true

    /**
     * Used when [isRunEnabled] is disabled to track if evaluate is needed when [isRunEnabled]
     * is re-enabled.
     */
    private var pendingEvaluation: Boolean = false

    /**
     * Determines if we are executing within [runFormula] block. It prevents to
     * enter [runFormula] block when we are already within it.
     */
    private var isRunning: Boolean = false

    /**
     * When we are within the [run] block, inputId allows us to notice when input has changed
     * and to re-run when that happens.
     */
    private var inputId: Int = 0

    /**
     * Global transition effect queue which executes side-effects after all formulas are idle.
     */
    private val globalEffectQueue = LinkedList<Effect>()

    /**
     * Determines if we are iterating through [globalEffectQueue]. It prevents us from
     * entering executeTransitionEffects block when we are already within it.
     */
    private var isExecutingEffects: Boolean = false

    /**
     * This is a global termination flag that indicates that upstream has disposed of the
     * this [FormulaRuntime] instance. We will not accept any more [onInput] changes and will
     * not emit any new [Output] events.
     */
    @Volatile
    private var isRuntimeTerminated: Boolean = false

    /**
     * Pending output to be emitted to the formula subscriber.
     */
    private val pendingOutput = AtomicReference<Any?>(NONE)
    private val isEmitting = AtomicBoolean(false)

    @Volatile private var output: Any? = NONE
    @Volatile private var onOutput: ((Output) -> Unit)? = null

    override val onError: (FormulaError) -> Unit = {
        config.onError?.invoke(it)
        FormulaPlugins.onError(it)
    }

    fun setOnOutput(onOutput: (Output) -> Unit) {
        this.onOutput = onOutput
    }

    fun onInput(input: Input, dispatcher: Dispatcher? = null) {
        queue.postUpdate(dispatcher ?: defaultDispatcher) {
            onInputInternal(input)
        }
    }

    private fun onInputInternal(input: Input) {
        if (isRuntimeTerminated) return

        val newKey = formula.key(input)
        val isKeyValid = this.input === NONE || key == newKey

        this.input = input
        this.key = newKey

        val current = manager
        if (current == null) {
            // First input arrived, need to start a formula manager
            startNewManager(input)
        } else if (!isKeyValid) {
            // Formula key changed, need to reset the formula state. We mark old manager as
            // terminated, will perform termination effects and then start a new manager.
            current.markAsTerminated()

            // Input changed, increment the id
            inputId += 1

            if (isRunning) {
                // Since we are already running, we let that function to take over.
                // No need to do anything more here
            } else {
                // Let's first execute side-effects
                current.performTermination()

                // Start new manager
                startNewManager(input)
            }
        } else {
            // Input changed, need to re-run
            inputId += 1
            run()
        }
    }

    fun terminate() {
        queue.postUpdate(defaultDispatcher, this::terminateInternal)
    }

    /**
     * Returns the latest [Output], including `null` for nullable outputs, or throws if no output
     * has been produced yet. This can happen if [onInput] has not run or the initial evaluation failed.
     */
    fun requireOutput(): Output {
        val value = output
        check(value !== NONE) { "Output is not available yet" }
        return castValue(value)
    }

    private fun terminateInternal() {
        if (isRuntimeTerminated) return
        isRuntimeTerminated = true
        scope.cancel()

        manager?.let { manager ->
            manager.markAsTerminated()

            /**
             * The way termination side-effects are performed:
             * - If we are not running, let's perform them here
             * - If we are running, runFormula() will handle them
             *
             * This way, we let runFormula() exit out before we terminate everything.
             */
            if (!isRunning) {
                terminateManager(manager)
            }
        }
    }

    override fun onPostTransition(effects: List<Effect>, evaluate: Boolean) {
        if (effects.isNotEmpty()) {
            // Using indices instead of allocating an iterator.
            for (index in effects.indices) {
                globalEffectQueue.addLast(effects[index])
            }
        }

        pendingEvaluation = pendingEvaluation || evaluate
        if (isRunEnabled) {
            runIfNeeded()
        }
    }

    override fun executeBatch(updates: List<() -> Unit>) {
        // Using default dispatcher for batch execution
        queue.postUpdate(defaultDispatcher) {
            // We disable run until all batch updates are processed
            isRunEnabled = false

            inspector?.onBatchStarted(updates.size)

            for (update in updates) {
                update()
            }
            /**
             * Re-enable run and check if there were any state changes or side-effects that
             * need to be run.
             */
            isRunEnabled = true

            runIfNeeded()

            inspector?.onBatchFinished()
        }
    }

    private fun runIfNeeded() {
        if (globalEffectQueue.isNotEmpty() || pendingEvaluation) {
            val evaluate = pendingEvaluation
            pendingEvaluation = false
            run(evaluate = evaluate)
        }
    }

    /**
     * Performs the evaluation and execution phases.
     */
    private fun run(evaluate: Boolean = true) {
        if (isRunning) return

        try {
            val manager = requireManager()

            if (evaluate) {
                var shouldRun = true
                while (shouldRun) {
                    val localInputId = inputId
                    isRunning = true

                    try {
                        inspector?.onRunStarted(true)
                        val currentInput = requireInput()
                        runFormula(manager, currentInput)
                    } finally {
                        isRunning = false
                        inspector?.onRunFinished()
                    }

                    /**
                     * If termination happened during runFormula() execution, let's perform
                     * termination side-effects here.
                     */
                    if (manager.isTerminated()) {
                        shouldRun = false
                        terminateManager(manager)

                        /**
                         *  If runtime has been terminated, there is nothing else to do.
                         */
                        if (!isRuntimeTerminated) {
                            /**
                             * Terminated manager with non-terminated runtime indicates that
                             * formula input has triggered a key change and we are resetting
                             * formula state. We need to start a new formula manager here.
                             */
                            startNewManager(requireInput())
                        }
                    } else {
                        shouldRun = localInputId != inputId
                    }
                }
            }

            if (isExecutingEffects) return
            executeTransitionEffects()

        } catch (e: Throwable) {
            isRunning = false

            val manager = requireManager()
            try {
                terminateInternal()
            } finally {
                if (e !is CascadingFormulaException) {
                    val error = FormulaError.Unhandled(manager.formulaType, e)
                    onError(error)
                }
            }
        }
    }

    /**
     * Runs formula evaluation.
     */
    private fun runFormula(manager: FormulaManagerImpl<Input, *, Output>, currentInput: Input) {
        val newValue = manager.run(currentInput)
        output = newValue
        pendingOutput.set(newValue)

        if (isValidationEnabled) {
            try {
                manager.setValidationRun(true)

                // We run evaluation again in validation mode which ensures validates
                // that inputs and outputs are stable and do not break equality across
                // identical runs.
                manager.run(currentInput)
            } finally {
                manager.setValidationRun(false)
            }
        }
    }

    /**
     * Iterates through and executes pending transition side-effects. It will keep going until the
     * whole queue is empty. If any transition happens due to an executed effect:
     * - If state change happens, [runFormula] will run before next effect is executed
     * - New transition effects will be added to [globalEffectQueue] which will be picked up within
     * this loop
     */
    private fun executeTransitionEffects() {
        isExecutingEffects = true
        while (globalEffectQueue.isNotEmpty()) {
            val effect = globalEffectQueue.pollFirst()
            val dispatcher = when (effect.type) {
                Effect.Unconfined -> Dispatcher.None
                Effect.Main -> Dispatcher.Main
                Effect.Background -> Dispatcher.Background
            }
            dispatcher.dispatch(effect)
        }
        isExecutingEffects = false
    }

    /**
     * Emits output to the formula subscriber.
     */
    private fun emitOutputIfNeeded() {
        while (pendingOutput.get() !== NONE && isEmitting.compareAndSet(false, true)) {
            try {
                // Claim before invoking the subscriber so a new publication of the same value
                // is not cleared after the callback returns.
                val value = pendingOutput.getAndSet(NONE)
                if (value !== NONE && !isRuntimeTerminated && manager?.isTerminated() != true) {
                    onOutput?.invoke(castValue(value))
                }
            } finally {
                isEmitting.set(false)
            }
            // Recheck after releasing ownership in case a publisher couldn't acquire it.
        }
    }

    /**
     * Creates a new formula manager and runs it.
     */
    private fun startNewManager(initialInput: Input) {
        manager = initManager(initialInput)
        run()
    }

    /**
     * Performs formula termination effects and executes transition effects if needed.
     */
    private fun terminateManager(manager: FormulaManagerImpl<Input, *, Output>) {
        manager.performTermination()
        if (!isExecutingEffects) {
            executeTransitionEffects()
        }
    }

    private fun initManager(initialInput: Input): FormulaManagerImpl<Input, *, Output> {
        return FormulaManagerImpl(
            delegate = this,
            formula = implementation,
            formulaType = formula.type(),
            initialInput = initialInput,
        )
    }

    // Visible for testing
    internal fun requireInput(): Input {
        val value = input
        check(value !== NONE) { "Input is not available yet" }
        return castValue(value)
    }

    // Visible for testing
    internal fun requireManager(): FormulaManagerImpl<Input, *, Output> {
        return checkNotNull(manager)
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> castValue(value: Any?): T = value as T

    private companion object {
        // Unlike null, this value is never a formula input or output.
        private val NONE = Any()
    }
}
