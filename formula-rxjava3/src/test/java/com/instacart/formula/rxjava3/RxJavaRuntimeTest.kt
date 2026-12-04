package com.instacart.formula.rxjava3

import com.instacart.formula.Snapshot
import com.instacart.formula.StatelessFormula
import io.reactivex.rxjava3.subjects.PublishSubject
import org.junit.Test

class RxJavaRuntimeTest {
    @Test fun `toFlow without an input`() {
        val formula = object : StatelessFormula<Unit, String>() {
            override fun Snapshot<Unit, Unit>.evaluate(): String {
                return "value"
            }
        }

        val observer = formula.toObservable().test()
        observer.assertValues("value")
        observer.assertNotComplete()
    }

    @Test fun `toFlow with a single input`() {
        val formula = object : StatelessFormula<String, String>() {
            override fun Snapshot<String, Unit>.evaluate(): String {
                return input
            }
        }

        val observer = formula.toObservable("input").test()
        observer.assertValues("input")
        observer.assertNotComplete()
    }

    @Test fun `toFlow with input observable`() {
        val relay = PublishSubject.create<String>()
        val formula = object : StatelessFormula<String, String>() {
            override fun Snapshot<String, Unit>.evaluate(): String {
                return input
            }
        }
        val observer = formula.toObservable(relay).test()
        observer.assertValues()

        relay.onNext("input-1")
        observer.assertValues("input-1")

        relay.onNext("input-2")
        observer.assertValues("input-1", "input-2")

        observer.assertNotComplete()
    }
}