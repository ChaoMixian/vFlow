package com.chaomixian.vflow.core.workflow

import android.content.Context
import com.chaomixian.vflow.core.workflow.model.WorkflowTile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class TileManagerTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    private val prefs
        get() = context.getSharedPreferences("vflow_tiles", Context.MODE_PRIVATE)

    @Before
    fun clearPreferences() {
        prefs.edit().clear().commit()
    }

    @Test
    fun `saveTile replaces an existing assignment at the same index`() {
        val manager = TileManager(context)

        manager.saveTile(WorkflowTile(tileIndex = 2, workflowId = "first"))
        manager.saveTile(WorkflowTile(tileIndex = 2, workflowId = "second"))

        assertEquals(listOf("second"), manager.getAllTiles().map(WorkflowTile::workflowId))
    }

    @Test
    fun `removeTile clears only the requested index`() {
        val manager = TileManager(context)
        manager.saveTile(WorkflowTile(tileIndex = 1, workflowId = "keep"))
        manager.saveTile(WorkflowTile(tileIndex = 2, workflowId = "remove"))

        manager.removeTile(2)

        assertEquals(listOf(1), manager.getAllTiles().map(WorkflowTile::tileIndex))
    }

    @Test
    fun `removeTileByWorkflowId clears every matching assignment`() {
        val manager = TileManager(context)
        manager.saveTile(WorkflowTile(tileIndex = 1, workflowId = "target"))
        manager.saveTile(WorkflowTile(tileIndex = 2, workflowId = "target"))
        manager.saveTile(WorkflowTile(tileIndex = 3, workflowId = "keep"))

        manager.removeTileByWorkflowId("target")

        assertEquals(listOf(3), manager.getAllTiles().map(WorkflowTile::tileIndex))
    }

    @Test
    fun `getAllTilesWithEmpty returns every tile slot`() {
        val manager = TileManager(context)
        manager.saveTile(WorkflowTile(tileIndex = 3, workflowId = "workflow"))

        val tiles = manager.getAllTilesWithEmpty()

        assertEquals(WorkflowTile.TILE_COUNT, tiles.size)
        assertEquals((0 until WorkflowTile.TILE_COUNT).toList(), tiles.map(WorkflowTile::tileIndex))
        assertEquals("workflow", tiles[3].workflowId)
        assertNull(tiles[0].workflowId)
    }

    @Test
    fun `concurrent saves at different indexes do not lose assignments`() {
        val manager = TileManager(context)
        val workerCount = 8
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(workerCount)
        try {
            val tasks = (0 until workerCount).map { index ->
                executor.submit {
                    start.await()
                    manager.saveTile(WorkflowTile(tileIndex = index, workflowId = "workflow-$index"))
                }
            }
            start.countDown()
            tasks.forEach { it.get(20, TimeUnit.SECONDS) }
        } finally {
            executor.shutdownNow()
        }

        val tiles = manager.getAllTiles().associateBy(WorkflowTile::tileIndex)
        assertEquals(workerCount, tiles.size)
        (0 until workerCount).forEach { index ->
            assertEquals("workflow-$index", tiles.getValue(index).workflowId)
        }
    }
}
