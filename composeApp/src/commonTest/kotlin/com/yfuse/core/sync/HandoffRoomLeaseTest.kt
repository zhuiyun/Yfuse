package com.yfuse.core.sync

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HandoffRoomLeaseTest {
    @Test
    fun leaveOrManualReplacementInvalidatesTheOldTimer() {
        val lease = HandoffRoomLease()
        assertFalse(lease.awaiting(1L))
        lease.start(2L)
        lease.observe(2L, 1, true)
        assertTrue(lease.awaiting(2L))
        lease.clear()
        assertFalse(lease.awaiting(2L))
        lease.start(3L)
        lease.observe(2L, 2, false)
        assertFalse(lease.awaiting(2L))
        assertTrue(lease.awaiting(3L))
    }

    @Test
    fun firstGuestOrRoleChangePermanentlyDisarmsTheTimer() {
        val lease = HandoffRoomLease()
        lease.start(1L)
        lease.observe(1L, 2, null)
        lease.observe(1L, 1, true)
        assertFalse(lease.awaiting(1L))
        lease.start(2L)
        lease.observe(2L, 1, false)
        assertFalse(lease.awaiting(2L))
    }
}
