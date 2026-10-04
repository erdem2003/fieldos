package com.fieldos.feature.workforce

import com.fieldos.core.workorders.Team
import kotlin.test.Test
import kotlin.test.assertEquals

class TeamLoadTest {
    private fun team(active: Int, members: Int) = Team("t", "T", memberUids = List(members) { "u$it" }, activeWorkOrders = active)

    @Test
    fun loadFollowsJobsPerPerson() {
        assertEquals(TeamLoad.Available, team(1, 4).load())
        assertEquals(TeamLoad.Busy, team(3, 3).load())
        assertEquals(TeamLoad.Busy, team(4, 2).load())
        assertEquals(TeamLoad.Overloaded, team(5, 2).load())
        assertEquals("1,3", team(4, 3).perPersonText())
    }
}
