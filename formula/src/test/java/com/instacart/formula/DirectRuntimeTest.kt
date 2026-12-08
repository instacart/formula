package com.instacart.formula

import com.google.common.truth.Truth.assertThat
import com.instacart.formula.internal.Try
import com.instacart.formula.test.TestEventCallback
import com.instacart.formula.types.InputIdentityFormula
import org.junit.Test

/**
 * [FormulaRuntimeTest] runs both `toObservable` and `toFlow` internally to ensure that both
 * implementations function identically. This test is used to capture various edge-cases
 * within [FormulaRuntime] that are not possible via indirect tests.
 */
class DirectRuntimeTest {

    @Test fun `requireInput throws before the first input`() {
        val root = InputIdentityFormula<Int>()

        val onOutput = TestEventCallback<Int>()
        val runtime = FormulaRuntime(
            formula = root,
            config = RuntimeConfig()
        )
        runtime.setOnOutput(onOutput)

        val result = Try {
            runtime.requireInput()
        }
        assertThat(result.errorOrNull()).isInstanceOf(IllegalStateException::class.java)
    }

    @Test fun `null input and output are present after the first run`() {
        val root = object : StatelessFormula<String?, String?>() {
            override fun Snapshot<String?, Unit>.evaluate(): String? = input
        }
        val onOutput = TestEventCallback<String?>()
        val runtime = FormulaRuntime(formula = root, config = RuntimeConfig())
        runtime.setOnOutput(onOutput)

        assertThat(Try { runtime.requireOutput() }.errorOrNull()).isInstanceOf(IllegalStateException::class.java)

        runtime.onInput(null)

        assertThat(runtime.requireInput()).isNull()
        assertThat(runtime.requireOutput()).isNull()
        assertThat(onOutput.values()).containsExactly(null as String?)
    }

    @Test fun `key changes reset state when input transitions to or from null`() {
        val root = object : Formula<String?, Int, Int>() {
            override fun key(input: String?): Any? = input

            override fun initialState(input: String?): Int = input?.length ?: 0

            override fun Snapshot<String?, Int>.evaluate(): Int = state
        }
        val onOutput = TestEventCallback<Int>()
        val runtime = FormulaRuntime(formula = root, config = RuntimeConfig())
        runtime.setOnOutput(onOutput)

        runtime.onInput(null)
        runtime.onInput("key")
        runtime.onInput(null)

        assertThat(onOutput.values()).containsExactly(0, 3, 0).inOrder()
    }

    @Test fun `publishing another null in the output callback delivers it after the callback returns`() {
        val root = object : StatelessFormula<Int, String?>() {
            override fun Snapshot<Int, Unit>.evaluate(): String? = null
        }
        val outputs = mutableListOf<String?>()
        val runtime = FormulaRuntime(formula = root, config = RuntimeConfig())
        runtime.setOnOutput { output ->
            outputs.add(output)
            if (outputs.size == 1) {
                runtime.onInput(1)
                assertThat(outputs).hasSize(1)
            }
        }

        runtime.onInput(0)

        assertThat(outputs).containsExactly(null, null)
    }

    @Test fun `requireManager will throw illegal state exception if it is null`() {
        val root = InputIdentityFormula<Int>()

        val onOutput = TestEventCallback<Int>()
        val runtime = FormulaRuntime(
            formula = root,
            config = RuntimeConfig()
        )
        runtime.setOnOutput(onOutput)

        val result = Try {
            runtime.requireManager()
        }
        assertThat(result.errorOrNull()).isInstanceOf(IllegalStateException::class.java)
    }

    @Test
    fun `input change when runtime is terminated does nothing`() {
        val root = InputIdentityFormula<Int>()

        val onOutput = TestEventCallback<Int>()
        val runtime = FormulaRuntime(
            formula = root,
            config = RuntimeConfig()
        )
        runtime.setOnOutput(onOutput)

        runtime.onInput(0)
        runtime.terminate()
        runtime.onInput(1)

        assertThat(onOutput.values()).containsExactly(0).inOrder()
    }

    @Test fun `it is safe to call terminate before first input initializes formula`() {
        val root = InputIdentityFormula<Int>()

        val onOutput = TestEventCallback<Int>()
        val runtime = FormulaRuntime(
            formula = root,
            config = RuntimeConfig()
        )
        runtime.setOnOutput(onOutput)

        runtime.terminate()
    }

    @Test fun `it is safe to call terminate multiple times`() {
        val root = InputIdentityFormula<Int>()

        val onOutput = TestEventCallback<Int>()
        val runtime = FormulaRuntime(
            formula = root,
            config = RuntimeConfig()
        )
        runtime.setOnOutput(onOutput)

        runtime.onInput(0)
        runtime.terminate()
        runtime.terminate()
        runtime.terminate()
    }
}