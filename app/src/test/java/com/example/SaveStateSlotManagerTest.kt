package com.example

import androidx.test.core.app.ApplicationProvider
import com.example.data.LauncherRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SaveStateSlotManagerTest {

    @Test
    fun slotPathsAndClampingWorkAsExpected() {
        val repo = LauncherRepository(ApplicationProvider.getApplicationContext())
        val game = "LEGO Batman (USA) [SLUS-21785].iso"

        val s0 = repo.getSaveStateFile(game, 0)
        val s3 = repo.getSaveStateFile(game, 3)
        val t2 = repo.getSaveStateThumbFile(game, 2)
        assertTrue(s0.name.endsWith(".ps2.slot0.state"))
        assertTrue(s3.name.endsWith(".ps2.slot3.state"))
        assertTrue(t2.name.endsWith(".ps2.slot2.png"))

        // Clamping protects against invalid indices
        assertEquals(s0.name, repo.getSaveStateFile(game, -5).name)
        assertEquals(s3.name, repo.getSaveStateFile(game, 99).name)
    }

    @Test
    fun listAndDeleteSlotsManageStateAndThumbnailTogether() {
        val repo = LauncherRepository(ApplicationProvider.getApplicationContext())
        val game = "LEGO_Batman_SLES_55135.iso"

        val sf = repo.getSaveStateFile(game, 1)
        val tf = repo.getSaveStateThumbFile(game, 1)
        sf.writeBytes(byteArrayOf(1, 2, 3, 4))
        tf.writeBytes(byteArrayOf(9, 8, 7))

        val slots = repo.listSaveStateSlots(game)
        assertEquals(LauncherRepository.SAVE_STATE_SLOT_COUNT, slots.size)
        assertFalse(slots[0].exists)
        assertTrue(slots[1].exists)
        assertEquals(4L, slots[1].sizeBytes)
        assertTrue(slots[1].hasThumb)
        assertFalse(slots[2].exists)
        assertFalse(slots[3].exists)

        assertTrue(repo.deleteSaveStateSlot(game, 1))
        val after = repo.listSaveStateSlots(game)
        assertFalse(after[1].exists)
        assertFalse(after[1].hasThumb)
        assertFalse(tf.exists())
    }
}
