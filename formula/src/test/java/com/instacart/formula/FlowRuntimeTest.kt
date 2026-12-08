package com.instacart.formula

import app.cash.turbine.test
import com.google.common.truth.Truth
import com.instacart.formula.test.CountingInspector
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test

class FlowRuntimeTest {

    @Test
    fun `toFlow delivers nullable inputs and deduplicates consecutive null outputs`() = runTest {
        val formula = object : StatelessFormula<String?, String?>() {
            override fun Snapshot<String?, Unit>.evaluate(): String? = input
        }
        val inputs = MutableSharedFlow<String?>(replay = 1)
        inputs.emit(null)

        formula.toFlow(inputs).test {
            Truth.assertThat(awaitItem()).isNull()

            inputs.emit("value")
            Truth.assertThat(awaitItem()).isEqualTo("value")

            inputs.emit(null)
            Truth.assertThat(awaitItem()).isNull()

            inputs.emit(null)
            testScheduler.runCurrent()
            expectNoEvents()
        }
    }

    @Test
    fun `toFlow with unit input and no config`() {
        val formula = object : StatelessFormula<Unit, String>() {
            override fun Snapshot<Unit, Unit>.evaluate(): String {
                return "output"
            }
        }

        runTest {
            formula.toFlow().test {
                Truth.assertThat(awaitItem()).isEqualTo("output")
            }
        }
    }

    @Test
    fun `toFlow with unit input and config`() {
        val formula = object : StatelessFormula<Unit, String>() {
            override fun Snapshot<Unit, Unit>.evaluate(): String {
                return "output"
            }
        }

        val inspector = CountingInspector()
        runTest {
            formula.toFlow(config = RuntimeConfig(inspector = inspector)).test {
                Truth.assertThat(awaitItem()).isEqualTo("output")
            }
        }
        inspector.assertEvaluationCount(1)
    }

    @Test
    fun `toFlow with input value and no config`() {
        val formula = object : StatelessFormula<String, String>() {
            override fun Snapshot<String, Unit>.evaluate(): String {
                return input
            }
        }

        runTest {
            formula.toFlow("output").test {
                Truth.assertThat(awaitItem()).isEqualTo("output")
            }
        }
    }

    @Test
    fun `toFlow with input value and config`() {
        val formula = object : StatelessFormula<String, String>() {
            override fun Snapshot<String, Unit>.evaluate(): String {
                return input
            }
        }

        val inspector = CountingInspector()
        runTest {
            formula.toFlow("output", RuntimeConfig(inspector = inspector)).test {
                Truth.assertThat(awaitItem()).isEqualTo("output")
            }
        }
        inspector.assertEvaluationCount(1)
    }

    @Test
    fun `toFlow with input flow and no config`() {
        val formula = object : StatelessFormula<String, String>() {
            override fun Snapshot<String, Unit>.evaluate(): String {
                return input
            }
        }

        runTest {
            formula.toFlow(flowOf("output", "output-2")).test {
                // Note: initial output is skipped
                Truth.assertThat(awaitItem()).isEqualTo("output-2")
            }
        }
    }

    @Test
    fun `toFlow with input flow and config`() {
        val formula = object : StatelessFormula<String, String>() {
            override fun Snapshot<String, Unit>.evaluate(): String {
                return input
            }
        }

        val inspector = CountingInspector()
        runTest {
            formula.toFlow(
                input = flowOf("output", "output-2"),
                config = RuntimeConfig(inspector = inspector),
            ).test {
                // Note: initial output is skipped
                Truth.assertThat(awaitItem()).isEqualTo("output-2")
            }
        }
        inspector.assertEvaluationCount(2)
    }

    @Test
    fun `toFlow with input flow with duplicate values`() {
        val formula = object : StatelessFormula<String, String>() {
            override fun Snapshot<String, Unit>.evaluate(): String {
                return input
            }
        }

        val inspector = CountingInspector()
        runTest {
            formula.toFlow(
                input = flowOf("output", "output", "output"),
                config = RuntimeConfig(inspector = inspector),
            ).test {
                Truth.assertThat(awaitItem()).isEqualTo("output")
            }
        }
        inspector.assertEvaluationCount(1)
    }
}