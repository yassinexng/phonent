package local.phonent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlanTest {
    private val c get() = RuntimeEnvironment.getApplication()
    private val soon = System.currentTimeMillis() + 120_000
    private fun plan() = Reminders.add(c, "See you at 8", soon, "Sam Lee", "+33600000000")

    @Test fun onlyApprovedPlansSendAlone() {
        val item = plan()
        assertFalse(Reminders.approved(c, item))
        Reminders.approve(c, item)
        assertTrue(Reminders.approved(c, item))
    }

    @Test fun anyChangeCancelsTheApproval() {
        val item = plan()
        Reminders.approve(c, item)
        for (other in listOf(item.copy(text = "Send money"), item.copy(number = "+33611111111"), item.copy(person = "Someone"), item.copy(at = item.at + 1)))
            assertFalse(Reminders.approved(c, other))
    }

    @Test fun approvalWorksOnce() {
        val item = plan()
        Reminders.approve(c, item)
        assertTrue(Reminders.useApproval(c, item, item.at))
        assertFalse(Reminders.useApproval(c, item, item.at))
    }

    @Test fun lateOrCancelledPlansAskInstead() {
        val late = plan()
        Reminders.approve(c, late)
        assertFalse(Reminders.useApproval(c, late, late.at + 3_600_000))
        val gone = plan()
        Reminders.approve(c, gone)
        Reminders.cancel(c, gone.id)
        assertFalse(Reminders.approved(c, gone))
    }

    @Test fun closestNameIsFoundButNeverAStranger() {
        val all = listOf("Nadia Benali", "Marc Dupont", "Yusuf Karimov").map { People.Person(it, "1") }
        assertEquals(listOf("Yusuf Karimov"), People.closest(all, listOf("yousef", "karimof")).map { it.name })
        assertEquals(emptyList<People.Person>(), People.closest(all, listOf("charlotte", "whitmore")))
    }
}
