package com.trvl.app.data

import com.trvl.app.work.CatalogWork
import com.trvl.app.work.WorkAction
import org.junit.Assert.assertEquals
import org.junit.Test

class CatalogWorkTest {
    @Test fun switchOnEnqueues() = assertEquals(WorkAction.ENQUEUE, CatalogWork.action(true))
    @Test fun switchOffCancels() = assertEquals(WorkAction.CANCEL, CatalogWork.action(false))
}
