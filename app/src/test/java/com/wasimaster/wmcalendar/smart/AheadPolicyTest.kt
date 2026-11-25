package com.wasimaster.wmcalendar.smart

import androidx.work.ExistingWorkPolicy
import androidx.work.WorkInfo.State
import org.junit.Assert.assertEquals
import org.junit.Test

class AheadPolicyTest {
    @Test fun aRunningLookGetsOneMoreAfterIt() {
        assertEquals(ExistingWorkPolicy.APPEND_OR_REPLACE, Ahead.policy(listOf(State.RUNNING)))
    }

    @Test fun oneAlreadyWaitingTakesTheAskIn() {
        // Behind a running one, or about to run: asking again must not chain a third.
        assertEquals(ExistingWorkPolicy.KEEP, Ahead.policy(listOf(State.RUNNING, State.BLOCKED)))
        assertEquals(ExistingWorkPolicy.KEEP, Ahead.policy(listOf(State.SUCCEEDED, State.ENQUEUED)))
        assertEquals(ExistingWorkPolicy.KEEP, Ahead.policy(listOf(State.ENQUEUED)))
    }

    @Test fun nothingThereStartsOne() {
        assertEquals(ExistingWorkPolicy.KEEP, Ahead.policy(emptyList()))
        assertEquals(ExistingWorkPolicy.KEEP, Ahead.policy(listOf(State.SUCCEEDED)))
    }
}
