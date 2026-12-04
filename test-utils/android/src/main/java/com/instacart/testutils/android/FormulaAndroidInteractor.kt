package com.instacart.testutils.android

import com.instacart.formula.android.ActivityStoreContext
import com.instacart.testutils.android.TestActivityConfigurator.ActivityContextInitEvent
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flatMapLatest

class FormulaAndroidInteractor {
    private val activityContexts = mutableListOf<ActivityContextInitEvent>()
    private val relay = MutableSharedFlow<Unit>(extraBufferCapacity = Int.MAX_VALUE, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    internal fun onActivityContextInitialized(event: ActivityContextInitEvent) {
        activityContexts.add(event)
        relay.tryEmit(Unit)
    }

    fun <T : Any> selectEvents(
        selector: (ActivityStoreContext<*>) -> Flow<T>
    ): Flow<T> {
        return relay.flatMapLatest {
            selector(lastActivityContext())
        }
    }

    private fun lastActivityContext(): ActivityStoreContext<*> {
        return activityContexts.last().activityContext
    }
}